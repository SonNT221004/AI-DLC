package com.aidlc.worker.workflow;

import static com.aidlc.worker.workflow.WorkflowTestHarness.REPO;
import static com.aidlc.worker.workflow.WorkflowTestHarness.awaitStatus;
import static com.aidlc.worker.workflow.WorkflowTestHarness.input;
import static org.assertj.core.api.Assertions.assertThat;

import com.aidlc.agent.AgentRequest;
import com.aidlc.agent.AgentResult;
import com.aidlc.agent.AgentRunner;
import com.aidlc.agent.AgentWorkspace;
import com.aidlc.agent.FailureInjection;
import com.aidlc.agent.StubAgentRunner;
import com.aidlc.contracts.event.AidlcEvent;
import com.aidlc.contracts.report.DefectCategory;
import com.aidlc.contracts.workflow.AidlcJobWorkflow;
import com.aidlc.contracts.workflow.ArtifactRef;
import com.aidlc.contracts.workflow.JobInput;
import com.aidlc.contracts.workflow.JobPhase;
import com.aidlc.contracts.workflow.JobResult;
import com.aidlc.contracts.workflow.JobState;
import com.aidlc.contracts.workflow.JobStatus;
import com.aidlc.contracts.workflow.RepositoryRef;
import com.aidlc.contracts.workflow.UnitStage;
import com.aidlc.contracts.workflow.UnitStatus;
import com.aidlc.contracts.workflow.signal.ApproveDocuments;
import com.aidlc.contracts.workflow.signal.BlockedAction;
import com.aidlc.contracts.workflow.signal.CancelRequest;
import com.aidlc.contracts.workflow.signal.ResolveBlocked;
import com.aidlc.contracts.workflow.signal.ReviewDecision;
import com.aidlc.contracts.workflow.signal.ReviewResult;
import com.aidlc.contracts.workflow.signal.ReviewRoute;
import com.aidlc.integrations.github.GitWorkspace;
import com.aidlc.integrations.jira.JiraIssue;
import com.aidlc.worker.construction.ConstructionActivitiesImpl;
import io.temporal.api.enums.v1.EventType;
import io.temporal.client.WorkflowStub;
import io.temporal.common.WorkflowExecutionHistory;
import io.temporal.testing.WorkflowReplayer;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ConstructionWorkflowTest {

    @TempDir
    Path dir;

    /** Ghi lại thứ tự gọi agent ("bước@unit") và góp ý nhận được. */
    static final class Recording implements AgentRunner {
        final AgentRunner delegate;
        final List<String> calls = new CopyOnWriteArrayList<>();
        final List<String> feedback = new CopyOnWriteArrayList<>();

        Recording(AgentRunner delegate) {
            this.delegate = delegate;
        }

        @Override
        public AgentResult run(AgentRequest r, AgentWorkspace ws) {
            String id = r.step().id() + (r.unitId() == null ? "" : "@" + r.unitId());
            calls.add(id);
            r.feedback().forEach(f -> feedback.add(id + " " + f));
            return delegate.run(r, ws);
        }

        long count(String id) {
            return calls.stream().filter(id::equals).count();
        }
    }

    static Recording stub(FailureInjection... plan) {
        return new Recording(new StubAgentRunner(2, List.of(plan)));
    }

    static FailureInjection fail(int revision, DefectCategory category, String unit) {
        return new FailureInjection("3.6", revision, category, unit, null, null);
    }

    static JobResult result(AidlcJobWorkflow wf) {
        return WorkflowTestHarness.result(wf);
    }

    static List<com.aidlc.contracts.event.EventType> types(List<AidlcEvent> events) {
        return events.stream().map(AidlcEvent::type).toList();
    }

    static UnitStatus unit(JobStatus s, String id) {
        return s.units().stream().filter(u -> u.unitId().equals(id)).findFirst().orElseThrow();
    }

    static ArtifactRef output(JobStatus s, String path) {
        return s.outputs().stream().filter(r -> r.path().equals(path)).findFirst()
                .orElseThrow(() -> new AssertionError("no output " + path));
    }

    static ReviewResult review(ReviewDecision d, ReviewRoute route, List<String> units, String delivery) {
        return new ReviewResult(d, route, "lead", "nhận xét " + delivery, units, "web-app", delivery);
    }

    /** Chạy RG, duyệt tài liệu, chờ PR mở. */
    static JobStatus toPullRequest(AidlcJobWorkflow wf) {
        awaitStatus(wf, st -> st.state() == JobState.AWAITING_DOCUMENT_APPROVAL);
        wf.approveDocuments(new ApproveDocuments("reviewer-1", 0, null));
        return awaitStatus(wf, st -> st.state() == JobState.AWAITING_PR_REVIEW);
    }

    String readBranchFile(WorkflowTestHarness h, String jobId, String path) throws IOException {
        Path clone = Files.createTempDirectory(dir, "read-");
        Files.delete(clone);
        var github = h.integrations.fakes(WorkflowTestHarness.ORG).github();
        try (GitWorkspace ws = GitWorkspace.checkout(github.remote(REPO), RepositoryRef.jobBranch(jobId), "main", clone)) {
            Path p = ws.dir().resolve(path);
            return Files.exists(p) ? Files.readString(p, StandardCharsets.UTF_8) : null;
        }
    }

    @Test
    void buildsUnitsInDependencyOrderOpensPullRequestAndCompletesOnMerge() throws Exception {
        Recording agent = stub();
        try (var h = new WorkflowTestHarness(dir, agent)) {
            AidlcJobWorkflow wf = h.start(input("job-c1"));
            JobStatus s = toPullRequest(wf);

            assertThat(s.phase()).isEqualTo(JobPhase.CONSTRUCTION);
            assertThat(s.units()).extracting(UnitStatus::stage).containsOnly(UnitStage.COMMITTED);
            assertThat(s.units()).extracting(UnitStatus::lockVersion).containsOnly(1);
            assertThat(s.gate().lastPassed()).isTrue();
            assertThat(s.gate().fixRound()).isZero();
            assertThat(s.completedSteps()).contains("unit-1/3.1", "unit-1/LOCK", "unit-2/COMMIT", "3.6", "GATE", "PR");
            // unit-2 phụ thuộc unit-1: thiết kế unit-2 chỉ bắt đầu sau khi unit-1 xong 3.5a/3.5b.
            assertThat(agent.calls.indexOf("3.1@unit-2")).isGreaterThan(agent.calls.indexOf("3.5a@unit-1"))
                    .isGreaterThan(agent.calls.indexOf("3.5b@unit-1"));
            assertThat(agent.calls.indexOf("3.6")).isGreaterThan(agent.calls.indexOf("3.5a@unit-2"));

            var fakes = h.integrations.fakes(WorkflowTestHarness.ORG);
            String head = fakes.github().branchHead(REPO, RepositoryRef.jobBranch("job-c1")).orElseThrow();
            assertThat(s.gate().commitSha()).isEqualTo(head);
            var pr = fakes.github().findOpenPullRequest(REPO, RepositoryRef.jobBranch("job-c1")).orElseThrow();
            assertThat(s.links().pullRequestUrl()).isEqualTo(pr.url());
            assertThat(pr.labels()).contains("aidlc");
            assertThat(readBranchFile(h, "job-c1", "backend/unit-2/src/index.ts")).contains("3.5a");
            assertThat(readBranchFile(h, "job-c1", "tests/bdd/features/unit-1.feature")).contains("@AC-1");
            assertThat(readBranchFile(h, "job-c1", "aidlc-docs/construction/unit-1/version-lock.json")).contains("\"version\" : 1");
            // Báo cáo 3.6 gắn đúng HEAD; không commit báo cáo (HEAD của PR = commit đã kiểm tra).
            String qa = new String(h.store.get(output(s, ConstructionActivitiesImpl.BUILD_AND_TEST + "bdd-qa-report.json")
                    .objectKey()).orElseThrow(), StandardCharsets.UTF_8);
            assertThat(qa).contains(head);
            assertThat(fakes.jira().issues()).filteredOn(i -> !i.issueType().equals("Epic"))
                    .extracting(JiraIssue::status).containsOnly("In Progress");
            assertThat(types(h.events)).containsExactly(com.aidlc.contracts.event.EventType.REQUIREMENT_GATHERING_COMPLETED,
                    com.aidlc.contracts.event.EventType.DEVELOPMENT_COMPLETED);
            assertThat(s.links().confluencePages()).containsKey("aidlc-docs/construction/unit-1/version-lock.json");

            fakes.github().simulateMerge(REPO, pr.number(), "lead");
            wf.reviewResult(review(ReviewDecision.APPROVED, null, List.of(), "merge-1"));
            JobResult r = result(wf);
            assertThat(r.finalState()).isEqualTo(JobState.COMPLETED);
            assertThat(r.releaseTag()).isEqualTo(ConstructionActivitiesImpl.tagName("job-c1"));
            assertThat(fakes.github().tag(REPO, r.releaseTag())).contains(head);
            JobStatus end = wf.getStatus();
            assertThat(new String(h.store.get(output(end, ConstructionActivitiesImpl.SIGNOFF_FILE).objectKey()).orElseThrow(),
                    StandardCharsets.UTF_8)).contains(head).contains("lead");
            assertThat(fakes.jira().issues()).extracting(JiraIssue::status).containsOnly("Done");

            // Tất định: replay history của job và của workflow con.
            WorkflowReplayer.replayWorkflowExecution(h.client().fetchHistory("job-c1"), AidlcJobWorkflowImpl.class);
            WorkflowReplayer.replayWorkflowExecution(h.client().fetchHistory("job-c1-unit-1-r1"), UnitPipelineWorkflowImpl.class);
        }
    }

    @Test
    void codeDefectGoesBackTo35aOnlyForTheFailingUnit() {
        Recording agent = stub(fail(0, DefectCategory.CODE, "unit-1"));
        try (var h = new WorkflowTestHarness(dir, agent)) {
            AidlcJobWorkflow wf = h.start(input("job-c2"));
            JobStatus s = toPullRequest(wf);
            assertThat(s.gate().fixRound()).isEqualTo(1);
            assertThat(s.gate().lastPassed()).isTrue();
            assertThat(agent.count("3.5a@unit-1")).isEqualTo(2);
            assertThat(agent.count("3.5b@unit-1")).isEqualTo(1);
            assertThat(agent.count("3.5a@unit-2")).isEqualTo(1);
            assertThat(agent.count("3.1@unit-1")).isEqualTo(1);
            assertThat(agent.count("3.6")).isEqualTo(2);
            assertThat(unit(s, "unit-1").lockVersion()).isEqualTo(1);
            assertThat(agent.feedback).anyMatch(f -> f.startsWith("3.5a@unit-1 [CODE] unit-1:code:stub"));
            assertThat(output(s, ConstructionActivitiesImpl.TRIAGE_FILE).version()).isEqualTo(1);
            wf.cancel(new CancelRequest("user-1", null));
            assertThat(result(wf).finalState()).isEqualTo(JobState.CANCELLED);
        }
    }

    @Test
    void contractDefectGoesBackTo31AndLocksANewVersion() throws Exception {
        Recording agent = stub(fail(0, DefectCategory.CONTRACT, "unit-2"));
        try (var h = new WorkflowTestHarness(dir, agent)) {
            AidlcJobWorkflow wf = h.start(input("job-c3"));
            JobStatus s = toPullRequest(wf);
            assertThat(unit(s, "unit-2").lockVersion()).isEqualTo(2);
            assertThat(unit(s, "unit-1").lockVersion()).isEqualTo(1);
            assertThat(agent.count("3.1@unit-2")).isEqualTo(2);
            assertThat(agent.count("3.2@unit-2")).isEqualTo(1);
            assertThat(agent.count("3.5a@unit-2")).isEqualTo(2);
            assertThat(agent.count("3.5b@unit-2")).isEqualTo(2);
            assertThat(readBranchFile(h, "job-c3", "aidlc-docs/construction/unit-2/version-lock.json")).contains("\"version\" : 2");
            String audit = new String(h.store.get(output(s, "aidlc-docs/audit/audit.md").objectKey()).orElseThrow(),
                    StandardCharsets.UTF_8);
            assertThat(audit).contains("LOCKED").contains("unit-2 v2; stale:");
            wf.cancel(new CancelRequest("user-1", null));
            result(wf);
        }
    }

    @Test
    void sameDefectBeyondThreeAttemptsBlocksThenRetryWithGuidance() {
        Recording agent = stub(fail(0, DefectCategory.CODE, "unit-1"), fail(1, DefectCategory.CODE, "unit-1"),
                fail(2, DefectCategory.CODE, "unit-1"), fail(3, DefectCategory.CODE, "unit-1"));
        try (var h = new WorkflowTestHarness(dir, agent)) {
            AidlcJobWorkflow wf = h.start(input("job-c4"));
            awaitStatus(wf, st -> st.state() == JobState.AWAITING_DOCUMENT_APPROVAL);
            wf.approveDocuments(new ApproveDocuments("reviewer-1", 0, null));
            JobStatus blocked = awaitStatus(wf, st -> st.state() == JobState.BLOCKED);
            assertThat(blocked.gate().fixRound()).isEqualTo(4);
            assertThat(blocked.blockedReason()).contains("unit-1:code:stub");
            assertThat(agent.count("3.5a@unit-1")).isEqualTo(4);
            assertThat(types(h.events)).contains(com.aidlc.contracts.event.EventType.JOB_BLOCKED);

            wf.resolveBlocked(new ResolveBlocked(BlockedAction.RETRY, null, "Kiểm tra lại null check ở service", "lead"));
            JobStatus s = awaitStatus(wf, st -> st.state() == JobState.AWAITING_PR_REVIEW);
            assertThat(s.blockedReason()).isNull();
            assertThat(agent.count("3.5a@unit-1")).isEqualTo(5);
            assertThat(agent.feedback).anyMatch(f -> f.startsWith("3.5a@unit-1") && f.contains("Kiểm tra lại null check"));
            wf.cancel(new CancelRequest("user-1", null));
            result(wf);
        }
    }

    @Test
    void blockedJobCanBeAborted() {
        Recording agent = stub(fail(0, DefectCategory.TEST_DATA, null), fail(1, DefectCategory.TEST_DATA, null),
                fail(2, DefectCategory.TEST_DATA, null), fail(3, DefectCategory.TEST_DATA, null));
        try (var h = new WorkflowTestHarness(dir, agent)) {
            AidlcJobWorkflow wf = h.start(input("job-c5"));
            awaitStatus(wf, st -> st.state() == JobState.AWAITING_DOCUMENT_APPROVAL);
            wf.approveDocuments(new ApproveDocuments("reviewer-1", 0, null));
            awaitStatus(wf, st -> st.state() == JobState.BLOCKED);
            // Lỗi dữ liệu test không gắn unit → 3.5b của mọi unit, 3.5a không chạy lại.
            assertThat(agent.count("3.5b@unit-2")).isEqualTo(4);
            assertThat(agent.count("3.5a@unit-2")).isEqualTo(1);
            wf.resolveBlocked(new ResolveBlocked(BlockedAction.ABORT, null, "dừng", "lead"));
            JobResult r = result(wf);
            assertThat(r.finalState()).isEqualTo(JobState.FAILED);
            assertThat(r.reason()).contains("aborted by lead");
            assertThat(types(h.events)).endsWith(com.aidlc.contracts.event.EventType.JOB_FAILED);
        }
    }

    @Test
    void reviewChangesRequestedForCodeThenDesignUpdateTheSamePullRequest() {
        Recording agent = stub();
        try (var h = new WorkflowTestHarness(dir, agent)) {
            AidlcJobWorkflow wf = h.start(input("job-c6"));
            JobStatus first = toPullRequest(wf);
            var fakes = h.integrations.fakes(WorkflowTestHarness.ORG);
            int prNumber = fakes.github().findOpenPullRequest(REPO, RepositoryRef.jobBranch("job-c6")).orElseThrow().number();

            wf.reviewResult(review(ReviewDecision.CHANGES_REQUESTED, ReviewRoute.CODE, List.of(), "d1"));
            JobStatus second = awaitStatus(wf, st -> st.state() == JobState.AWAITING_PR_REVIEW
                    && !st.gate().commitSha().equals(first.gate().commitSha()));
            assertThat(agent.count("3.5a@unit-1")).isEqualTo(2);
            assertThat(agent.count("3.5a@unit-2")).isEqualTo(2);
            assertThat(agent.count("3.1@unit-1")).isEqualTo(1);
            assertThat(agent.feedback).anyMatch(f -> f.startsWith("3.5a@unit-2 Review PR (lead, CODE): nhận xét d1"));

            // Giao lại cùng delivery → bỏ qua.
            wf.reviewResult(review(ReviewDecision.APPROVED, null, List.of(), "d1"));
            wf.reviewResult(review(ReviewDecision.CHANGES_REQUESTED, ReviewRoute.DESIGN, List.of("unit-1"), "d2"));
            JobStatus third = awaitStatus(wf, st -> st.state() == JobState.AWAITING_PR_REVIEW
                    && !st.gate().commitSha().equals(second.gate().commitSha()));
            assertThat(unit(third, "unit-1").lockVersion()).isEqualTo(2);
            assertThat(unit(third, "unit-2").lockVersion()).isEqualTo(1);
            assertThat(agent.count("3.1@unit-1")).isEqualTo(2);
            assertThat(agent.count("3.1@unit-2")).isEqualTo(1);

            assertThat(fakes.github().findOpenPullRequest(REPO, RepositoryRef.jobBranch("job-c6")).orElseThrow().number())
                    .isEqualTo(prNumber);
            assertThat(types(h.events)).filteredOn(t -> t == com.aidlc.contracts.event.EventType.DEVELOPMENT_COMPLETED).hasSize(3);

            wf.reviewResult(review(ReviewDecision.APPROVED, null, List.of(), "d3"));
            assertThat(result(wf).finalState()).isEqualTo(JobState.COMPLETED);
        }
    }

    @Test
    void abandonEndsTheCycle() {
        try (var h = new WorkflowTestHarness(dir, stub())) {
            AidlcJobWorkflow wf = h.start(input("job-c7"));
            toPullRequest(wf);
            wf.reviewResult(review(ReviewDecision.ABANDON, null, List.of(), "close-1"));
            JobResult r = result(wf);
            assertThat(r.finalState()).isEqualTo(JobState.NEEDS_NEW_CYCLE);
            assertThat(r.reason()).contains("abandoned by lead");
        }
    }

    @Test
    void lockRejectionRerunsDesignWithTheProblemsAsFeedback() {
        StubAgentRunner stub = new StubAgentRunner(2);
        // Lần đầu 3.1 của unit-1 viết scenario thiếu tag @AC-2 → LOCK từ chối → 3.1 chạy lại.
        Recording agent = new Recording((r, ws) -> {
            AgentResult res = stub.run(r, ws);
            if (r.step().id().equals("3.1") && "unit-1".equals(r.unitId()) && r.revision() == 0) {
                ws.write("tests/bdd/features/unit-1.feature", "Feature: x\n  @AC-1\n  Scenario: only one\n    When GET /unit-1/items\n");
            }
            return res;
        });
        try (var h = new WorkflowTestHarness(dir, agent)) {
            AidlcJobWorkflow wf = h.start(input("job-c8"));
            JobStatus s = toPullRequest(wf);
            assertThat(agent.count("3.1@unit-1")).isEqualTo(2);
            assertThat(agent.count("3.2@unit-1")).isEqualTo(1);
            assertThat(agent.feedback).anyMatch(f -> f.startsWith("3.1@unit-1 3.1: AC-2 has no scenario"));
            assertThat(unit(s, "unit-1").lockVersion()).isEqualTo(1);
            wf.cancel(new CancelRequest("user-1", null));
            result(wf);
        }
    }

    @Test
    void cancelWhileUnitsAreBeingBuiltStopsChildWorkflows() throws Exception {
        StubAgentRunner stub = new StubAgentRunner(2);
        AgentRunner slow = (r, ws) -> {
            if (r.step().id().equals("3.5a")) {
                try {
                    Thread.sleep(3_000);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
            return stub.run(r, ws);
        };
        try (var h = new WorkflowTestHarness(dir, slow)) {
            AidlcJobWorkflow wf = h.start(input("job-c9"));
            awaitStatus(wf, st -> st.state() == JobState.AWAITING_DOCUMENT_APPROVAL);
            wf.approveDocuments(new ApproveDocuments("reviewer-1", 0, null));
            awaitStatus(wf, st -> st.units().stream().anyMatch(u -> u.stage() == UnitStage.IMPLEMENTING));
            wf.cancel(new CancelRequest("user-1", "đổi ý"));
            assertThat(result(wf).finalState()).isEqualTo(JobState.CANCELLED);
            EventType last = null;
            for (int i = 0; i < 100; i++) {
                WorkflowExecutionHistory child = h.client().fetchHistory("job-c9-unit-1-r1");
                last = child.getLastEvent().getEventType();
                if (last == EventType.EVENT_TYPE_WORKFLOW_EXECUTION_CANCELED
                        || last == EventType.EVENT_TYPE_WORKFLOW_EXECUTION_TERMINATED) {
                    break;
                }
                Thread.sleep(100);
            }
            assertThat(last).isIn(EventType.EVENT_TYPE_WORKFLOW_EXECUTION_CANCELED,
                    EventType.EVENT_TYPE_WORKFLOW_EXECUTION_TERMINATED);
            assertThat(h.integrations.fakes(WorkflowTestHarness.ORG).github()
                    .findOpenPullRequest(REPO, RepositoryRef.jobBranch("job-c9"))).isEmpty();
        }
    }

    @Test
    void jobContinuesAfterWorkerRestartDuringReview() {
        try (var h = new WorkflowTestHarness(dir, stub())) {
            AidlcJobWorkflow wf = h.start(input("job-c10"));
            JobStatus before = toPullRequest(wf);
            h.awaitEvent(com.aidlc.contracts.event.EventType.DEVELOPMENT_COMPLETED);
            h.restartWorker(stub());
            assertThat(awaitStatus(wf, st -> true).units()).isEqualTo(before.units());
            wf.reviewResult(review(ReviewDecision.CHANGES_REQUESTED, ReviewRoute.CODE, List.of("unit-2"), "r1"));
            JobStatus after = awaitStatus(wf, st -> st.state() == JobState.AWAITING_PR_REVIEW
                    && !st.gate().commitSha().equals(before.gate().commitSha()));
            assertThat(after.completedSteps()).contains("unit-2/3.5a");
            wf.reviewResult(review(ReviewDecision.APPROVED, null, List.of(), "r2"));
            assertThat(result(wf).finalState()).isEqualTo(JobState.COMPLETED);
            assertThat(h.events.stream().map(AidlcEvent::eventId).distinct().count()).isEqualTo(h.events.size());
        }
    }

    @Test
    void singleUnitWithoutUiSkipsFrontendAndDisabledNfrSteps() throws Exception {
        try (var h = new WorkflowTestHarness(dir, new Recording(new StubAgentRunner(1)))) {
            var profile = new com.aidlc.contracts.workflow.ProjectProfile(null, false, false, true, null);
            var settings = new com.aidlc.contracts.workflow.JobSettings(null, null, 0, 0, 0, Map.of("3.2", false));
            JobInput in = input("job-c11", profile, settings);
            AidlcJobWorkflow wf = h.start(in);
            JobStatus s = toPullRequest(wf);
            assertThat(s.skippedSteps()).contains("unit-1/3.2", "unit-1/3.3");
            assertThat(s.outputs()).extracting(ArtifactRef::path).noneMatch(p -> p.startsWith("frontend/"));
            assertThat(readBranchFile(h, "job-c11", "backend/unit-1/src/index.ts")).isNotNull();
            wf.cancel(new CancelRequest("user-1", null));
            result(wf);
        }
    }
}
