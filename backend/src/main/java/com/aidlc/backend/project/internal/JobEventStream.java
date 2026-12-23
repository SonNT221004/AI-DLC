package com.aidlc.backend.project.internal;

import com.aidlc.backend.notification.api.JobEventReceived;
import java.io.IOException;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArraySet;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * Các kết nối SSE theo job. Gửi event:
 * <ul>
 *   <li>{@code job}: {@link JobView} mỗi khi trạng thái trong DB đổi (sau commit)</li>
 *   <li>{@code event}: event nghiệp vụ từ RabbitMQ (qua Notification), ví dụ {@code job.blocked}</li>
 * </ul>
 * Chỉ giữ trong bộ nhớ một instance; khi chạy nhiều instance backend cần chuyển sang Redis pub/sub (M9).
 */
@Component
class JobEventStream {

    private static final Logger log = LoggerFactory.getLogger(JobEventStream.class);

    private final Map<UUID, Set<SseEmitter>> emitters = new ConcurrentHashMap<>();
    private final JobRepository jobs;
    private final JobRecorder recorder;
    private final ProjectProperties props;

    JobEventStream(JobRepository jobs, JobRecorder recorder, ProjectProperties props) {
        this.jobs = jobs;
        this.recorder = recorder;
        this.props = props;
    }

    SseEmitter subscribe(JobView initial) {
        SseEmitter emitter = new SseEmitter(props.jobs().sseTimeout().toMillis());
        Set<SseEmitter> set = emitters.computeIfAbsent(initial.id(), k -> new CopyOnWriteArraySet<>());
        set.add(emitter);
        Runnable remove = () -> set.remove(emitter);
        emitter.onCompletion(remove);
        emitter.onTimeout(remove);
        emitter.onError(e -> remove.run());
        send(initial.id(), emitter, "job", initial);
        return emitter;
    }

    int subscribers(UUID jobId) {
        return emitters.getOrDefault(jobId, Set.of()).size();
    }

    @TransactionalEventListener(fallbackExecution = true)
    void on(JobChanged e) {
        pushJob(e.jobId());
    }

    @TransactionalEventListener(fallbackExecution = true)
    void on(JobEventReceived e) {
        UUID jobId;
        try {
            jobId = UUID.fromString(e.jobId());
        } catch (RuntimeException ex) {
            return;
        }
        broadcast(jobId, "event", e);
        pushJob(jobId);
    }

    private void pushJob(UUID jobId) {
        if (subscribers(jobId) == 0) {
            return;
        }
        jobs.findById(jobId).ifPresent(job -> broadcast(jobId, "job", recorder.view(job, null)));
    }

    private void broadcast(UUID jobId, String name, Object data) {
        for (SseEmitter emitter : emitters.getOrDefault(jobId, Set.of())) {
            send(jobId, emitter, name, data);
        }
    }

    private void send(UUID jobId, SseEmitter emitter, String name, Object data) {
        try {
            emitter.send(SseEmitter.event().name(name).data(data));
        } catch (IOException | IllegalStateException e) {
            log.debug("SSE client of job {} gone: {}", jobId, e.toString());
            emitters.getOrDefault(jobId, Set.of()).remove(emitter);
            emitter.completeWithError(e);
        }
    }
}
