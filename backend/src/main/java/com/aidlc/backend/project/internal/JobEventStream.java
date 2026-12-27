package com.aidlc.backend.project.internal;

import com.aidlc.backend.notification.api.JobEventReceived;
import com.aidlc.contracts.workflow.JobStatus;
import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArraySet;
import java.util.concurrent.atomic.AtomicLong;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * Tiến độ realtime của job qua SSE ({@code GET /api/orgs/{org}/jobs/{job}/events}). Các event:
 * <ul>
 *   <li>{@code job}: {@link JobView} đầy đủ, kèm {@code live} (unit, cổng G, outputs...) khi job đang chạy.
 *       Gửi ngay khi kết nối, rồi mỗi khi view đổi. View giống lần gửi trước thì không gửi lại.</li>
 *   <li>{@code event}: event nghiệp vụ từ RabbitMQ (qua Notification), ví dụ {@code job.blocked}.</li>
 *   <li>{@code end}: job đã kết thúc ({@code state}, {@code reason}); server đóng stream ngay sau đó.</li>
 *   <li>comment {@code :keepalive} mỗi {@code aidlc.jobs.sse-heartbeat} (mặc định 15 giây).</li>
 * </ul>
 *
 * <p>Nguồn thay đổi (D-M9.1):
 * <ul>
 *   <li>{@link JobChanged} sau commit: duyệt, webhook, đồng bộ định kỳ...;</li>
 *   <li>{@link JobEventReceived}: event từ worker;</li>
 *   <li>poll: job đang có người xem thì query Temporal mỗi {@code aidlc.jobs.sse-poll-interval} (mặc định 2 giây),
 *       vì tiến độ từng unit chỉ có trong query, không phải lúc nào cũng làm đổi DB.</li>
 * </ul>
 *
 * <p>Kết nối lại: mỗi event có {@code id} tăng dần. {@code Last-Event-ID} không cần thiết, vì event {@code job}
 * đầu tiên là ảnh chụp đầy đủ; event nghiệp vụ bị lỡ vẫn có trong danh sách notification.
 *
 * <p>Nhiều instance backend: {@link JobStreamFanout} ({@code aidlc.jobs.sse-fanout=redis}) đưa tín hiệu tới
 * mọi instance; instance nào giữ kết nối thì gửi.
 */
@Component
class JobEventStream {

    private static final Logger log = LoggerFactory.getLogger(JobEventStream.class);
    static final long RECONNECT_MILLIS = 3000;

    private final Map<UUID, Set<SseEmitter>> emitters = new ConcurrentHashMap<>();
    private final Map<UUID, JobStatus> live = new ConcurrentHashMap<>();
    private final Map<UUID, JobView> lastSent = new ConcurrentHashMap<>();
    private final Map<UUID, AtomicLong> ids = new ConcurrentHashMap<>();
    private final JobRepository jobs;
    private final JobRecorder recorder;
    private final JobStatusSynchronizer synchronizer;
    private final JobStreamFanout fanout;
    private final ProjectProperties props;

    JobEventStream(JobRepository jobs, JobRecorder recorder, JobStatusSynchronizer synchronizer, JobStreamFanout fanout,
            ProjectProperties props) {
        this.jobs = jobs;
        this.recorder = recorder;
        this.synchronizer = synchronizer;
        this.fanout = fanout;
        this.props = props;
    }

    SseEmitter subscribe(JobView initial) {
        UUID jobId = initial.id();
        SseEmitter emitter = new SseEmitter(props.jobs().sseTimeout().toMillis());
        if (initial.endedAt() != null) {
            // Job đã kết thúc: ảnh chụp cuối + end, không giữ kết nối.
            try {
                emitter.send(SseEmitter.event().id("1").name("job").reconnectTime(RECONNECT_MILLIS).data(initial));
                emitter.send(SseEmitter.event().id("2").name("end").data(end(initial)));
                emitter.complete();
            } catch (IOException | IllegalStateException e) {
                emitter.completeWithError(e);
            }
            return emitter;
        }
        Set<SseEmitter> set = emitters.computeIfAbsent(jobId, k -> new CopyOnWriteArraySet<>());
        set.add(emitter);
        Runnable remove = () -> remove(jobId, emitter);
        emitter.onCompletion(remove);
        emitter.onTimeout(remove);
        emitter.onError(e -> remove.run());
        if (initial.live() != null) {
            live.put(jobId, initial.live());
        }
        send(jobId, emitter, "job", initial);
        return emitter;
    }

    int subscribers(UUID jobId) {
        return emitters.getOrDefault(jobId, Set.of()).size();
    }

    @TransactionalEventListener(fallbackExecution = true)
    void on(JobChanged e) {
        fanout.publish(new JobStreamSignal(e.jobId(), null));
    }

    @TransactionalEventListener(fallbackExecution = true)
    void on(JobEventReceived e) {
        UUID jobId;
        try {
            jobId = UUID.fromString(e.jobId());
        } catch (RuntimeException ex) {
            return;
        }
        fanout.publish(new JobStreamSignal(jobId, e));
    }

    /** Tín hiệu từ {@link JobStreamFanout} (instance này hoặc instance khác). */
    void deliver(JobStreamSignal signal) {
        if (subscribers(signal.jobId()) == 0) {
            return;
        }
        if (signal.event() != null) {
            broadcast(signal.jobId(), "event", signal.event());
        }
        pushJob(signal.jobId());
    }

    /** Job đang có người xem: query Temporal, ghi DB nếu đổi, gửi view mới (kèm live). */
    @Scheduled(fixedDelayString = "${aidlc.jobs.sse-poll-interval:PT2S}", initialDelayString = "PT2S")
    void pollLive() {
        for (UUID jobId : emitters.keySet()) {
            try {
                synchronizer.sync(jobId, status -> live.put(jobId, status));
                pushJob(jobId);
            } catch (RuntimeException e) {
                log.debug("SSE poll of job {} failed: {}", jobId, e.toString());
            }
        }
    }

    /** Comment giữ kết nối; đồng thời phát hiện client đã đi. */
    @Scheduled(fixedDelayString = "${aidlc.jobs.sse-heartbeat:PT15S}", initialDelayString = "${aidlc.jobs.sse-heartbeat:PT15S}")
    void heartbeat() {
        emitters.forEach((jobId, set) -> {
            for (SseEmitter emitter : set) {
                try {
                    emitter.send(SseEmitter.event().comment("keepalive"));
                } catch (IOException | IllegalStateException e) {
                    gone(jobId, emitter, e);
                }
            }
        });
    }

    private void pushJob(UUID jobId) {
        Set<SseEmitter> set = emitters.get(jobId);
        if (set == null || set.isEmpty()) {
            return;
        }
        // Một luồng gửi cho mỗi job: poll và event không xen nhau làm view cũ đến sau view mới.
        synchronized (set) {
            Job job = jobs.findById(jobId).orElse(null);
            if (job == null) {
                return;
            }
            JobView view = recorder.view(job, job.isActive() ? live.get(jobId) : null);
            if (view.equals(lastSent.put(jobId, view))) {
                return;
            }
            broadcast(jobId, "job", view);
            if (!job.isActive()) {
                broadcast(jobId, "end", end(view));
                set.forEach(SseEmitter::complete);
                forget(jobId);
            }
        }
    }

    private static Map<String, Object> end(JobView view) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("state", view.state());
        data.put("reason", view.failureReason());
        data.put("releaseTag", view.releaseTag());
        return data;
    }

    private void broadcast(UUID jobId, String name, Object data) {
        for (SseEmitter emitter : emitters.getOrDefault(jobId, Set.of())) {
            send(jobId, emitter, name, data);
        }
    }

    private void send(UUID jobId, SseEmitter emitter, String name, Object data) {
        long id = ids.computeIfAbsent(jobId, k -> new AtomicLong()).incrementAndGet();
        try {
            emitter.send(SseEmitter.event().id(Long.toString(id)).name(name).reconnectTime(RECONNECT_MILLIS).data(data));
        } catch (IOException | IllegalStateException e) {
            gone(jobId, emitter, e);
        }
    }

    private void gone(UUID jobId, SseEmitter emitter, Exception e) {
        log.debug("SSE client of job {} gone: {}", jobId, e.toString());
        remove(jobId, emitter);
        try {
            emitter.completeWithError(e);
        } catch (RuntimeException ignored) {
            // đã đóng
        }
    }

    private void remove(UUID jobId, SseEmitter emitter) {
        Set<SseEmitter> set = emitters.get(jobId);
        if (set != null) {
            set.remove(emitter);
            if (set.isEmpty()) {
                cleanup(jobId);
            }
        }
    }

    /** Không còn ai xem job: bỏ trạng thái đã cache. */
    private void cleanup(UUID jobId) {
        if (emitters.computeIfPresent(jobId, (k, set) -> set.isEmpty() ? null : set) == null) {
            forget(jobId);
        }
    }

    private void forget(UUID jobId) {
        emitters.remove(jobId);
        live.remove(jobId);
        lastSent.remove(jobId);
        ids.remove(jobId);
    }
}
