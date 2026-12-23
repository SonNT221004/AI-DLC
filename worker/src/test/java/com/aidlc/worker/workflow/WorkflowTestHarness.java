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

    final TestWorkflowEnvironment env = TestWorkflowEnvironment.newInstance();
    final IntegrationClients integrations;
    final InMemoryObjectStore store = new InMemoryObjectStore();
    final JobFiles files = new JobFiles(store);
    final List<AidlcEvent> events = new CopyOnWriteArrayList<>();
    private final WorkerProperties props;
    private AgentRunner runner;
    private WorkerFactory factory;

    WorkflowTestHarness(Path dir, AgentRunner runner) {
        this.runner = runner;
        this.integrations = new IntegrationClients(new IntegrationsProperties("fake", null, null, null,
                new IntegrationsProperties.Fake(dir.resolve("fake-github"), null, null, null, null)), null, null, WebhookSink.NONE);
        this.props = new WorkerProperties(true, null, dir.resolve("work"), 2, null, null);
        this.factory = env.getWorkerFactory();
        register(factory);
        env.start();
    }

    WorkflowTestHarness(Path dir) {
        this(dir, new StubAgentRunner());
    }

    private void register(WorkerFactory f) {
        Worker worker = f.newWorker(AidlcJobWorkflow.TASK_QUEUE);
        EventActivities recorder = events::add;
        TemporalWorkerConfig.register(worker, new OrchestratorActivitiesImpl(props, files, integrations),
                new AgentActivitiesImpl(runner, files), new PublishActivitiesImpl(integrations, files), recorder,
                new ConstructionActivitiesImpl(props, files, integrations));
    }

    /** Dừng worker hiện tại và chạy worker mới (cache workflow trống → phải replay history). */
    void restartWorker(AgentRunner newRunner) {
        factory.shutdownNow();
        factory.awaitTermination(10, java.util.concurrent.TimeUnit.SECONDS);
        this.runner = newRunner;
        factory = WorkerFactory.newInstance(env.getWorkflowClient());
        register(factory);
        factory.start();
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
                // Ngay sau khi đổi worker, query có thể hết hạn khi server còn chờ sticky queue của worker cũ.
                continue;
            }
            if (condition.test(last)) {
                return last;
            }
            if (last.state().isTerminal()) {
                throw new AssertionError("job ended before condition was reached: " + last);
            }
            try {
                Thread.sleep(50);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(e);
            }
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
        env.close();
    }
}
