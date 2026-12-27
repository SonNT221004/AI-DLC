package com.aidlc.worker.workflow;

import com.aidlc.agent.AgentRunner;
import com.aidlc.agent.StubAgentRunner;
import com.aidlc.contracts.event.AidlcEvent;
import com.aidlc.contracts.workflow.AidlcJobWorkflow;
import com.aidlc.contracts.workflow.JobInput;
import com.aidlc.contracts.workflow.JobSettings;
import com.aidlc.contracts.workflow.JobStatus;
import com.aidlc.contracts.workflow.ProjectProfile;
import com.aidlc.contracts.workflow.RepositoryRef;
import com.aidlc.integrations.IntegrationClients;
import com.aidlc.integrations.IntegrationsProperties;
import com.aidlc.integrations.github.WebhookSink;
import com.aidlc.shared.storage.InMemoryObjectStore;
import com.aidlc.worker.activity.AgentActivitiesImpl;
import com.aidlc.worker.activity.EventActivities;
import com.aidlc.worker.activity.OrchestratorActivitiesImpl;
import com.aidlc.worker.activity.PublishActivitiesImpl;
import com.aidlc.worker.config.TemporalWorkerConfig;
import com.aidlc.worker.construction.ConstructionActivitiesImpl;
import com.aidlc.worker.config.WorkerProperties;
import com.aidlc.worker.files.JobFiles;
import io.temporal.client.WorkflowClient;
import io.temporal.client.WorkflowOptions;
import io.temporal.testing.TestWorkflowEnvironment;
import io.temporal.worker.Worker;
import io.temporal.worker.WorkerFactory;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Predicate;

/**
 * Môi trường Temporal test (time-skipping) với activity thật: integrations fake, object store trong bộ nhớ,
 * agent do test chọn. Event được ghi lại để kiểm tra.
 */
final class WorkflowTestHarness implements AutoCloseable {

    static final String ORG = "org-1";
    static final RepositoryRef REPO = new RepositoryRef("acme", "shop", "main");

    /**
     * Không cache workflow (không sticky queue): mỗi workflow task replay lại từ history, nên mọi test đều kiểm tra
     * tính tất định (kể cả sau {@link #restartWorker}, D-M6.7).
     */
    static final io.temporal.worker.WorkerFactoryOptions FACTORY_OPTIONS = com.aidlc.worker.config.TemporalWorkerConfig.factoryOptionsBuilder()
            .setWorkflowCacheSize(0)
            .build();

    final TestWorkflowEnvironment env = TestWorkflowEnvironment.newInstance(
            io.temporal.testing.TestEnvironmentOptions.newBuilder().setWorkerFactoryOptions(FACTORY_OPTIONS).build());
    final IntegrationClients integrations;
    final InMemoryObjectStore store = new InMemoryObjectStore();
    final JobFiles files = new JobFiles(store);
    final List<AidlcEvent> events = new CopyOnWriteArrayList<>();
    /** eventId của mọi lần gọi publish (kể cả lần lỗi). */
    final List<String> eventAttempts = new CopyOnWriteArrayList<>();
    /** Số lần publish tới sẽ lỗi (giả lập broker sập); âm = lỗi mãi. */
    final java.util.concurrent.atomic.AtomicInteger eventFailures = new java.util.concurrent.atomic.AtomicInteger();
    private final WorkerProperties props;
    private volatile AgentRunner runner;

    WorkflowTestHarness(Path dir, AgentRunner runner) {
        this.runner = runner;
        this.integrations = new IntegrationClients(new IntegrationsProperties("fake", null, null, null,
                new IntegrationsProperties.Fake(dir.resolve("fake-github"), null, null, null, null)), null, null, WebhookSink.NONE);
        this.props = new WorkerProperties(true, null, dir.resolve("work"), 2, null, null, null);
        register(env.getWorkerFactory());
        env.start();
    }

    WorkflowTestHarness(Path dir) {
        this(dir, new StubAgentRunner());
    }

    private void register(WorkerFactory f) {
        Worker worker = f.newWorker(AidlcJobWorkflow.TASK_QUEUE);
        EventActivities recorder = e -> {
            eventAttempts.add(e.eventId());
            if (eventFailures.getAndUpdate(n -> n > 0 ? n - 1 : n) != 0) {
                throw new IllegalStateException("broker unavailable (simulated)");
            }
            events.add(e);
        };
        TemporalWorkerConfig.register(worker, new OrchestratorActivitiesImpl(props, files, integrations),
                new AgentActivitiesImpl((request, ws) -> runner.run(request, ws), files),
                new PublishActivitiesImpl(integrations, files), recorder,
                new ConstructionActivitiesImpl(props, files, integrations));
    }

    /**
     * Chờ event loại {@code type} được publish. Workflow đặt state chờ duyệt trước khi ghi tiến độ và publish,
     * nên test "restart khi đang chờ người" chờ event để chắc workflow đã rảnh (chỉ còn chờ timer/signal).
     */
    void awaitEvent(com.aidlc.contracts.event.EventType type) {
        long deadline = System.nanoTime() + Duration.ofSeconds(60).toNanos();
        while (events.stream().noneMatch(e -> e.type() == type)) {
            if (System.nanoTime() > deadline) {
                throw new AssertionError("event " + type + " not published; events: " + events);
            }
            pause(50);
        }
        // Workflow task sau khi activity xong (bắt đầu timer chờ) cần một chút để hoàn tất.
        pause(300);
    }

    private static void pause(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    /**
     * "Restart" worker: đổi agent runner; mọi workflow task sau đó vẫn được dựng lại từ đầu bằng replay history
     * (worker không cache, xem {@link #FACTORY_OPTIONS}), giống hệt worker vừa khởi động.
     *
     * <p>Không tạo WorkerFactory thứ hai: test server in-process luôn giao task/query cho long-poll cũ nhất. Poll của
     * worker đã {@code shutdownNow} vẫn nhận task và giữ ~60 giây; worker đã {@code suspendPolling} nhận rồi không
     * xử lý. Cả hai cách đều làm test lỗi không ổn định (D-M6.7). Kill process worker thật kiểm tra trên compose (M9).
     */
    void restartWorker(AgentRunner newRunner) {
        this.runner = newRunner;
    }

    WorkflowClient client() {
        return env.getWorkflowClient();
    }

    static JobInput input(String jobId, ProjectProfile profile, JobSettings settings) {
        return new JobInput(jobId, "prj-1", ORG, 1, "user-1", "Xây shop bán sách online", List.of("page-in-1"),
                profile, REPO, "SPACE", "PROJ", settings);
    }

    static JobInput input(String jobId) {
        return input(jobId, ProjectProfile.defaults(), JobSettings.defaults());
    }

    AidlcJobWorkflow start(JobInput in) {
        AidlcJobWorkflow wf = client().newWorkflowStub(AidlcJobWorkflow.class, WorkflowOptions.newBuilder()
                .setWorkflowId(in.jobId())
                .setTaskQueue(AidlcJobWorkflow.TASK_QUEUE)
                .build());
        WorkflowClient.start(wf::run, in);
        return client().newWorkflowStub(AidlcJobWorkflow.class, in.jobId());
    }

    /** Hỏi trạng thái tới khi thỏa (thời gian thật; không cho time-skipping chạy timer chờ duyệt). */
    static JobStatus awaitStatus(AidlcJobWorkflow wf, Predicate<JobStatus> condition) {
        long deadline = System.nanoTime() + Duration.ofSeconds(60).toNanos();
        JobStatus last = null;
        while (System.nanoTime() < deadline) {
            try {
                last = wf.getStatus();
            } catch (io.temporal.client.WorkflowServiceException e) {
                // Query hết hạn (10 giây) khi không worker nào trả lời kịp: hỏi lại.
                pause(200);
                continue;
            }
            if (condition.test(last)) {
                return last;
            }
            if (last.state().isTerminal()) {
                throw new AssertionError("job ended before condition was reached: " + last);
            }
            pause(50);
        }
        throw new AssertionError("condition not reached; last status: " + last);
    }

    /**
     * Kết quả job. Không dùng {@code getResult()} không giới hạn: long-poll của test server đôi khi bỏ lỡ event
     * hoàn tất và chờ mãi (workflow đã xong). Chờ theo từng khoảng ngắn, mỗi lần đọc lại history.
     */
    static com.aidlc.contracts.workflow.JobResult result(AidlcJobWorkflow wf) {
        var stub = io.temporal.client.WorkflowStub.fromTyped(wf);
        for (int i = 0; i < 12; i++) {
            try {
                return stub.getResult(10, java.util.concurrent.TimeUnit.SECONDS,
                        com.aidlc.contracts.workflow.JobResult.class);
            } catch (java.util.concurrent.TimeoutException e) {
                // thử lại
            }
        }
        throw new AssertionError("job did not finish within 120s; last status: " + wf.getStatus());
    }

    @Override
    public void close() {
        // Chờ activity đang chạy (vd. push JGit sau khi job bị hủy) xong trước khi JUnit xóa @TempDir:
        // trên Windows file pack đang mở thì không xóa được.
        WorkerFactory factory = env.getWorkerFactory();
        factory.shutdown();
        factory.awaitTermination(30, java.util.concurrent.TimeUnit.SECONDS);
        env.close();
    }
}
