package com.aidlc.worker.workflow;

import static com.aidlc.worker.workflow.WorkflowTestHarness.awaitStatus;
import static com.aidlc.worker.workflow.WorkflowTestHarness.input;
import static org.assertj.core.api.Assertions.assertThat;

import com.aidlc.agent.AgentException;
import com.aidlc.agent.AgentRequest;
import com.aidlc.agent.AgentResult;
import com.aidlc.agent.AgentRunner;
import com.aidlc.agent.AgentWorkspace;
import com.aidlc.agent.StubAgentRunner;
import com.aidlc.contracts.event.AidlcEvent;
import com.aidlc.contracts.event.EventType;
import com.aidlc.contracts.workflow.AidlcJobWorkflow;
import com.aidlc.contracts.workflow.ArtifactRef;
import com.aidlc.contracts.workflow.JobPhase;
import com.aidlc.contracts.workflow.JobResult;
import com.aidlc.contracts.workflow.JobSettings;
import com.aidlc.contracts.workflow.JobState;
import com.aidlc.contracts.workflow.JobStatus;
import com.aidlc.contracts.workflow.ProjectProfile;
import com.aidlc.contracts.workflow.ProjectType;
import com.aidlc.contracts.workflow.signal.ApproveDocuments;
import com.aidlc.contracts.workflow.signal.CancelRequest;
import com.aidlc.contracts.workflow.signal.DocumentChangeRequest;
import com.aidlc.integrations.jira.JiraIssue;
import com.aidlc.worker.activity.PublishedPages;
import io.temporal.client.WorkflowStub;
import io.temporal.common.WorkflowExecutionHistory;
import io.temporal.testing.WorkflowReplayer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class RequirementGatheringWorkflowTest {

    static final List<String> ALL_RG = List.of(
            "0.1", "0.2", "0.3", "1.1", "1.2", "1.3", "1.4", "2.2", "2.3", "2.4", "2.5", "2.6", "2.7", "2.8");

    @TempDir
    Path dir;

    static ArtifactRef output(JobStatus s, String path) {
        return s.outputs().stream().filter(r -> r.path().equals(path)).findFirst()
                .orElseThrow(() -> new AssertionError("no output " + path));
    }

    static List<EventType> types(List<AidlcEvent> events) {
        return events.stream().map(AidlcEvent::type).toList();
    }

    static JobResult result(AidlcJobWorkflow wf) {
        return WorkflowTestHarness.result(wf);
    }

    @Test
    void runsRequirementGatheringPublishesAndWaitsForApproval() throws Exception {
        try (var h = new WorkflowTestHarness(dir)) {
            AidlcJobWorkflow wf = h.start(input("job-1"));
            JobStatus s = awaitStatus(wf, st -> st.state() == JobState.AWAITING_DOCUMENT_APPROVAL);

            // Greenfield (repo fake chỉ có README) → bỏ 2.1; có UI → 1.3, 2.5 chạy; 2 unit → 2.8 chạy.
            assertThat(s.phase()).isEqualTo(JobPhase.REQUIREMENT_GATHERING);
            assertThat(s.completedSteps()).containsExactlyElementsOf(ALL_RG);
            assertThat(s.skippedSteps()).containsExactly("2.1", "2.8c");
            assertThat(s.documentRevision()).isZero();
            assertThat(s.units()).extracting(u -> u.unitId()).containsExactly("unit-1", "unit-2");
            assertThat(s.units().get(1).dependsOn()).containsExactly("unit-1");
            assertThat(s.outputs()).allMatch(r -> r.version() == 1 || r.path().endsWith("aidlc-state.md")
                    || r.path().endsWith("audit.md"));
            assertThat(new String(h.store.get(output(s, "aidlc-docs/workspace-detection.md").objectKey()).orElseThrow(),
                    StandardCharsets.UTF_8)).contains("GREENFIELD").contains("typescript");

            // Confluence: trang gốc + một trang mỗi file. Jira: epic + 2 task gắn epic.
            var fakes = h.integrations.fakes(WorkflowTestHarness.ORG);
            int docCount = s.outputs().size();
            assertThat(fakes.confluence().pages()).hasSize(docCount + 1);
            assertThat(s.links().confluencePages()).containsKey(PublishedPages.INDEX).hasSize(docCount + 1);
            List<JiraIssue> issues = fakes.jira().issues();
            assertThat(issues).hasSize(3);
            assertThat(s.links().jiraEpic()).isNotNull();
            assertThat(s.links().jiraTasks()).containsOnlyKeys("unit-1", "unit-2");
            assertThat(issues.stream().filter(i -> "Task".equals(i.issueType())))
                    .allMatch(i -> s.links().jiraEpic().equals(i.parentKey()));

            assertThat(types(h.events)).containsExactly(EventType.REQUIREMENT_GATHERING_COMPLETED);
            AidlcEvent e = h.events.get(0);
            assertThat(e.eventId()).isEqualTo("job-1:requirement_gathering.completed:1");
            assertThat(e.links().jiraEpic()).isEqualTo(s.links().jiraEpic());

            wf.approveDocuments(new ApproveDocuments("reviewer-1", 0, "ok"));
            JobStatus after = awaitStatus(wf, st -> st.phase() == JobPhase.CONSTRUCTION);
            assertThat(after.phase()).isEqualTo(JobPhase.CONSTRUCTION);

            wf.cancel(new CancelRequest("user-1", "stop after RG"));
            JobResult r = result(wf);
            assertThat(r.finalState()).isEqualTo(JobState.CANCELLED);
            assertThat(r.reason()).isEqualTo("stop after RG");
            assertThat(r.links().jiraEpic()).isEqualTo(s.links().jiraEpic());

            // Workflow tất định: replay history trên code hiện tại không lỗi.
            WorkflowExecutionHistory history = h.client().fetchHistory("job-1");
            WorkflowReplayer.replayWorkflowExecution(history, AidlcJobWorkflowImpl.class);
        }
    }

    @Test
    void changeRequestRerunsAffectedStepsAndRepublishesIdempotently() throws Exception {
        try (var h = new WorkflowTestHarness(dir)) {
            AidlcJobWorkflow wf = h.start(input("job-2"));
            JobStatus first = awaitStatus(wf, st -> st.state() == JobState.AWAITING_DOCUMENT_APPROVAL);
            var fakes = h.integrations.fakes(WorkflowTestHarness.ORG);
            int pagesBefore = fakes.confluence().pages().size();

            wf.requestDocumentChanges(new DocumentChangeRequest("reviewer-1", "Thêm yêu cầu thanh toán COD",
                    List.of("2.3"), 0));
            JobStatus s = awaitStatus(wf, st -> st.state() == JobState.AWAITING_DOCUMENT_APPROVAL && st.documentRevision() == 1);

            // 2.3 và các bước phía sau có phiên bản mới; bước trước giữ nguyên.
            assertThat(output(s, "aidlc-docs/inception/requirements.md").version()).isEqualTo(2);
            assertThat(output(s, "aidlc-docs/inception/stories.md").version()).isEqualTo(2);
            assertThat(output(s, "aidlc-docs/ideation/intent-statement.md").version()).isEqualTo(1);
            assertThat(output(s, "aidlc-docs/ideation/intent-statement.md"))
                    .isEqualTo(output(first, "aidlc-docs/ideation/intent-statement.md"));
            String requirements = new String(h.store.get(output(s, "aidlc-docs/inception/requirements.md").objectKey())
                    .orElseThrow(), StandardCharsets.UTF_8);
            assertThat(requirements).contains("Thêm yêu cầu thanh toán COD");

            // Không trang/issue trùng.
            assertThat(fakes.confluence().pages()).hasSize(pagesBefore);
            assertThat(fakes.jira().issues()).hasSize(3);
            assertThat(h.events).extracting(AidlcEvent::eventId).containsExactly(
                    "job-2:requirement_gathering.completed:1", "job-2:requirement_gathering.completed:2");

            // Duyệt nhầm bản cũ bị bỏ qua.
            wf.approveDocuments(new ApproveDocuments("reviewer-1", 0, null));
            Thread.sleep(300);
            assertThat(wf.getStatus().state()).isEqualTo(JobState.AWAITING_DOCUMENT_APPROVAL);

            wf.approveDocuments(new ApproveDocuments("reviewer-1", 1, null));
            awaitStatus(wf, st -> st.phase() == JobPhase.CONSTRUCTION);
            wf.cancel(new CancelRequest("user-1", null));
            assertThat(result(wf).finalState()).isEqualTo(JobState.CANCELLED);

            String audit = new String(h.store.get(output(wf.getStatus(), "aidlc-docs/audit/audit.md").objectKey())
                    .orElseThrow(), StandardCharsets.UTF_8);
            assertThat(audit).contains("CHANGES_REQUESTED", "DOCUMENTS_APPROVED", "CANCELLED");
        }
    }

    @Test
    void brownfieldSingleUnitWithoutUiOrPublicApi() {
        try (var h = new WorkflowTestHarness(dir, new StubAgentRunner(1))) {
            var profile = new ProjectProfile(ProjectType.BROWNFIELD, false, false, false, null);
            AidlcJobWorkflow wf = h.start(input("job-3", profile, JobSettings.defaults()));
            JobStatus s = awaitStatus(wf, st -> st.state() == JobState.AWAITING_DOCUMENT_APPROVAL);
            // Khai báo brownfield thắng kết quả quét → 2.1 chạy; không UI → bỏ 1.3, 2.5; 1 unit + không API → bỏ 2.8,
            // orchestrator tự ghi phase-check (2.8c).
            assertThat(s.completedSteps()).contains("2.1", "2.8c");
            assertThat(new String(h.store.get(output(s, "aidlc-docs/inception/phase-check-inception.md").objectKey()).orElseThrow(),
                    StandardCharsets.UTF_8)).contains("2.8 Contract Design không chạy").contains("đủ output");
            assertThat(s.skippedSteps()).containsExactly("1.3", "2.5", "2.8");
            assertThat(s.outputs()).extracting(ArtifactRef::path).contains("aidlc-docs/codekb/architecture.md");
            wf.cancel(new CancelRequest("user-1", null));
            assertThat(result(wf).finalState()).isEqualTo(JobState.CANCELLED);
        }
    }

    @Test
    void stepFlagDisablesConditionalStep() {
        try (var h = new WorkflowTestHarness(dir)) {
            var settings = new JobSettings(null, null, 0, 0, 0, Map.of("2.2", false));
            AidlcJobWorkflow wf = h.start(input("job-4", ProjectProfile.defaults(), settings));
            JobStatus s = awaitStatus(wf, st -> st.state() == JobState.AWAITING_DOCUMENT_APPROVAL);
            assertThat(s.skippedSteps()).containsExactly("2.1", "2.2", "2.8c");
            wf.cancel(new CancelRequest("user-1", null));
            result(wf);
        }
    }

    @Test
    void retryableAgentFailureIsRetried() {
        Map<String, AtomicInteger> calls = new ConcurrentHashMap<>();
        StubAgentRunner stub = new StubAgentRunner();
        AgentRunner flaky = (req, ws) -> {
            int n = calls.computeIfAbsent(req.step().id(), k -> new AtomicInteger()).incrementAndGet();
            if (req.step().id().equals("1.2") && n == 1) {
                throw new AgentException("LLM gateway timeout", true);
            }
            return stub.run(req, ws);
        };
        try (var h = new WorkflowTestHarness(dir, flaky)) {
            AidlcJobWorkflow wf = h.start(input("job-5"));
            awaitStatus(wf, st -> st.state() == JobState.AWAITING_DOCUMENT_APPROVAL);
            assertThat(calls.get("1.2").get()).isEqualTo(2);
            assertThat(calls.get("1.1").get()).isEqualTo(1);
            wf.cancel(new CancelRequest("user-1", null));
            result(wf);
        }
    }

    @Test
    void invalidAgentOutputFailsJobAndPublishesJobFailed() {
        AgentRunner broken = new AgentRunner() {
            final StubAgentRunner stub = new StubAgentRunner();

            @Override
            public AgentResult run(AgentRequest req, AgentWorkspace ws) {
                if (req.step().id().equals("2.7")) {
                    req.outputs().forEach(o -> ws.write(o, o.endsWith(".json") ? "{\"units\":[]}" : "x"));
                    return new AgentResult("bad");
                }
                return stub.run(req, ws);
            }
        };
        try (var h = new WorkflowTestHarness(dir, broken)) {
            AidlcJobWorkflow wf = h.start(input("job-6"));
            JobResult r = result(wf);
            assertThat(r.finalState()).isEqualTo(JobState.FAILED);
            assertThat(r.reason()).contains("no units");
            assertThat(types(h.events)).containsExactly(EventType.JOB_FAILED);
            assertThat(h.events.get(0).detail()).contains("no units");
            JobStatus s = wf.getStatus();
            assertThat(s.state()).isEqualTo(JobState.FAILED);
            assertThat(s.completedSteps()).doesNotContain("2.7");
        }
    }

    @Test
    void nonRetryableAgentFailureStopsImmediately() {
        AtomicInteger calls = new AtomicInteger();
        AgentRunner misconfigured = (req, ws) -> {
            calls.incrementAndGet();
            throw new AgentException("model not configured", false);
        };
        try (var h = new WorkflowTestHarness(dir, misconfigured)) {
            JobResult r = result(h.start(input("job-7")));
            assertThat(r.finalState()).isEqualTo(JobState.FAILED);
            assertThat(r.reason()).contains("model not configured");
            assertThat(calls.get()).isEqualTo(1);
        }
    }

    @Test
    void approvalRemindersThenTimeout() {
        try (var h = new WorkflowTestHarness(dir)) {
            var settings = new JobSettings(Duration.ofHours(24), Duration.ofHours(72), 0, 0, 0, null);
            AidlcJobWorkflow wf = h.start(input("job-8", ProjectProfile.defaults(), settings));
            // getResult cho phép time-skipping: 72 giờ trôi qua ngay.
            JobResult r = result(wf);
            assertThat(r.finalState()).isEqualTo(JobState.FAILED);
            assertThat(r.reason()).contains("approval timed out");
            assertThat(types(h.events)).containsExactly(EventType.REQUIREMENT_GATHERING_COMPLETED,
                    EventType.APPROVAL_REMINDER, EventType.APPROVAL_REMINDER, EventType.JOB_FAILED);
            assertThat(h.events.get(1).eventId()).isEqualTo("job-8:job.approval_reminder:1");
        }
    }

    @Test
    void cancelWhileAgentStepIsRunning() {
        AgentRunner slow = new AgentRunner() {
            final StubAgentRunner stub = new StubAgentRunner();

            @Override
            public AgentResult run(AgentRequest req, AgentWorkspace ws) {
                if (req.step().id().equals("2.3")) {
                    try {
                        Thread.sleep(3_000);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                }
                return stub.run(req, ws);
            }
        };
        try (var h = new WorkflowTestHarness(dir, slow)) {
            AidlcJobWorkflow wf = h.start(input("job-9"));
            awaitStatus(wf, st -> "2.3".equals(st.currentStep()));
            wf.cancel(new CancelRequest("user-1", "wrong intent"));
            JobResult r = result(wf);
            assertThat(r.finalState()).isEqualTo(JobState.CANCELLED);
            JobStatus s = wf.getStatus();
            assertThat(s.completedSteps()).contains("2.2").doesNotContain("2.3", "2.4");
            assertThat(s.currentStep()).isNull();
            assertThat(h.events).isEmpty();
            assertThat(h.integrations.fakes(WorkflowTestHarness.ORG).confluence().pages()).isEmpty();
        }
    }

    @Test
    void jobContinuesAfterWorkerRestart() {
        try (var h = new WorkflowTestHarness(dir)) {
            AidlcJobWorkflow wf = h.start(input("job-10"));
            JobStatus before = awaitStatus(wf, st -> st.state() == JobState.AWAITING_DOCUMENT_APPROVAL);
            h.awaitEvent(EventType.REQUIREMENT_GATHERING_COMPLETED);

            h.restartWorker(new StubAgentRunner());

            // Worker mới không có cache: dựng lại trạng thái bằng replay rồi xử lý góp ý.
            assertThat(awaitStatus(wf, st -> true).completedSteps()).isEqualTo(before.completedSteps());
            wf.requestDocumentChanges(new DocumentChangeRequest("reviewer-1", "Bổ sung persona admin", List.of("2.4"), 0));
            JobStatus s = awaitStatus(wf, st -> st.state() == JobState.AWAITING_DOCUMENT_APPROVAL && st.documentRevision() == 1);
            assertThat(output(s, "aidlc-docs/inception/personas.md").version()).isEqualTo(2);
            assertThat(output(s, "aidlc-docs/inception/requirements.md").version()).isEqualTo(1);
            wf.approveDocuments(new ApproveDocuments("reviewer-1", 1, null));
            awaitStatus(wf, st -> st.phase() == JobPhase.CONSTRUCTION);
            wf.cancel(new CancelRequest("user-1", null));
            assertThat(result(wf).finalState()).isEqualTo(JobState.CANCELLED);
            assertThat(h.integrations.fakes(WorkflowTestHarness.ORG).jira().issues()).hasSize(3);
            assertThat(h.events.stream().map(AidlcEvent::eventId).collect(Collectors.toSet())).hasSize(h.events.size());
        }
    }
}
