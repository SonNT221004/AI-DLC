package com.aidlc.worker.workflow;

import com.aidlc.contracts.event.AidlcEvent;
import com.aidlc.contracts.event.EventType;
import com.aidlc.contracts.stagegraph.StageGraph;
import com.aidlc.contracts.stagegraph.StageGraphs;
import com.aidlc.contracts.stagegraph.StageStep;
import com.aidlc.contracts.workflow.AidlcJobWorkflow;
import com.aidlc.contracts.workflow.ArtifactRef;
import com.aidlc.contracts.workflow.JobInput;
import com.aidlc.contracts.workflow.JobLinks;
import com.aidlc.contracts.workflow.JobPhase;
import com.aidlc.contracts.workflow.JobResult;
import com.aidlc.contracts.workflow.JobState;
import com.aidlc.contracts.workflow.JobStatus;
import com.aidlc.contracts.workflow.UnitStage;
import com.aidlc.contracts.workflow.UnitStatus;
import com.aidlc.contracts.workflow.signal.ApproveDocuments;
import com.aidlc.contracts.workflow.signal.CancelRequest;
import com.aidlc.contracts.workflow.signal.DocumentChangeRequest;
import com.aidlc.contracts.workflow.signal.ResolveBlocked;
import com.aidlc.contracts.workflow.signal.ReviewResult;
import com.aidlc.worker.activity.AgentActivities;
import com.aidlc.worker.activity.EventActivities;
import com.aidlc.worker.activity.Failures;
import com.aidlc.worker.activity.JiraSynced;
import com.aidlc.worker.activity.OrchestratorActivities;
import com.aidlc.worker.activity.ProgressInput;
import com.aidlc.worker.activity.PublishActivities;
import com.aidlc.worker.activity.PublishDocumentsInput;
import com.aidlc.worker.activity.PublishedPages;
import com.aidlc.worker.activity.StepOutcome;
import com.aidlc.worker.activity.StepRunInput;
import com.aidlc.worker.activity.SyncJiraInput;
import com.aidlc.worker.stagegraph.ConditionEvaluator;
import com.aidlc.worker.stagegraph.Facts;
import com.aidlc.worker.stagegraph.UnitSpec;
import io.temporal.failure.ApplicationFailure;
import io.temporal.failure.CanceledFailure;
import io.temporal.failure.TemporalFailure;
import io.temporal.workflow.CancellationScope;
import io.temporal.workflow.Workflow;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.slf4j.Logger;

/**
 * Workflow một job AIDLC.
 *
 * <p>Requirement Gathering: đọc stage graph (activity, nên giá trị nằm trong history), chạy lần lượt
 * 0.1 → 2.8 theo {@code after}, bỏ bước có điều kiện sai; đẩy tài liệu lên Confluence, đồng bộ Jira,
 * publish {@code requirement_gathering.completed}; rồi chờ duyệt (nhắc lại theo chu kỳ, hết hạn → FAILED).
 * Góp ý → chạy lại bước được nhắm và các bước phía sau dùng output của nó, đẩy lại (idempotent).
 *
 * <p>Construction (3.1–3.6) làm ở M5; hiện tại sau khi duyệt job ở trạng thái CONSTRUCTION đến khi bị hủy.
 *
 * <p>Code ở đây phải tất định: không I/O, không đồng hồ hệ thống, chỉ map có thứ tự.
 */
public class AidlcJobWorkflowImpl implements AidlcJobWorkflow {

    private static final Logger log = Workflow.getLogger(AidlcJobWorkflowImpl.class);

    static final String PUBLISH_STEP = "PUBLISH";

    private final OrchestratorActivities orchestrator =
            Workflow.newActivityStub(OrchestratorActivities.class, ActivityPolicies.ORCHESTRATOR);
    private final AgentActivities agents = Workflow.newActivityStub(AgentActivities.class, ActivityPolicies.AGENT);
    private final PublishActivities publisher = Workflow.newActivityStub(PublishActivities.class, ActivityPolicies.PUBLISH);
    private final EventActivities events = Workflow.newActivityStub(EventActivities.class, ActivityPolicies.EVENTS);

    private JobInput input;
    private StageGraph graph;
    private JobState state = JobState.REQUIREMENT_GATHERING;
    private JobPhase phase = JobPhase.REQUIREMENT_GATHERING;
    private String currentStep;
    private final List<String> completed = new ArrayList<>();
    private final List<String> skipped = new ArrayList<>();
    private final Map<String, Integer> runs = new LinkedHashMap<>();
    private final Map<String, ArtifactRef> workspace = new LinkedHashMap<>();
    private final Map<String, Object> facts = new LinkedHashMap<>();
    private Map<String, String> techStack = Map.of();
    private List<UnitSpec> units = List.of();
    private JobLinks links = JobLinks.empty();
    private int documentRevision;
    private String failureReason;
    private final List<ProgressInput.AuditEntry> audit = new ArrayList<>();
    private final Map<EventType, Integer> eventSequence = new EnumMap<>(EventType.class);

    private ApproveDocuments approval;
    private final Deque<DocumentChangeRequest> changeRequests = new ArrayDeque<>();
    private CancelRequest cancelRequest;
    private CancellationScope mainScope;

    @Override
    public JobResult run(JobInput jobInput) {
        this.input = jobInput;
        audit(jobInput.requestedBy(), "STARTED", "cycle " + jobInput.cycle());
        if (cancelRequest != null) {
            // Signal cancel đến trước khi workflow kịp chạy.
            return cancelled();
        }
        JobResult[] result = new JobResult[1];
        mainScope = Workflow.newCancellationScope(() -> result[0] = execute());
        try {
            mainScope.run();
            return result[0];
        } catch (CanceledFailure e) {
            return cancelled();
        } catch (TemporalFailure e) {
            if (cancelRequest != null || isCancellation(e)) {
                return cancelled();
            }
            return failed(describe(e));
        }
    }

    private JobResult execute() {
        currentStep = "LOAD_GRAPH";
        graph = orchestrator.loadStageGraph();
        facts.putAll(Facts.initial(input, graph));
        techStack = input.profile().defaultTechStack();

        List<StageStep> steps = StageGraphs.topologicalOrder(graph.requirementGathering());
        for (StageStep step : steps) {
            runStep(step, List.of());
        }
        publishDocuments();
        awaitDocumentApproval();
        return construction();
    }

    // ---------------------------------------------------------------- Requirement Gathering

    private void runStep(StageStep step, List<String> feedback) {
        boolean enabled;
        try {
            enabled = ConditionEvaluator.test(step.condition(), facts);
        } catch (IllegalArgumentException e) {
            throw ApplicationFailure.newNonRetryableFailure("step " + step.id() + " condition: " + e.getMessage(),
                    Failures.INVALID_GRAPH);
        }
        if (!enabled) {
            completed.remove(step.id());
            if (!skipped.contains(step.id())) {
                skipped.add(step.id());
            }
            log.info("step {} skipped by condition", step.id());
            return;
        }
        currentStep = step.id();
        int revision = runs.getOrDefault(step.id(), 0);
        StepRunInput in = new StepRunInput(input, step, null, workspace, facts, techStack, feedback, revision);
        StepOutcome out = step.isAgent() ? agents.runAgentStep(in) : orchestrator.runCodeStep(in);
        for (ArtifactRef ref : out.outputs()) {
            workspace.put(ref.path(), ref);
        }
        facts.putAll(out.facts());
        if (!out.techStack().isEmpty()) {
            techStack = out.techStack();
        }
        if (!out.units().isEmpty()) {
            units = out.units();
        }
        runs.put(step.id(), revision + 1);
        skipped.remove(step.id());
        if (!completed.contains(step.id())) {
            completed.add(step.id());
        }
        currentStep = null;
    }

    /** Đẩy toàn bộ tài liệu lên Confluence, đồng bộ Jira, ghi trạng thái, publish event. */
    private void publishDocuments() {
        currentStep = PUBLISH_STEP;
        List<ArtifactRef> docs = workspace.values().stream()
                .sorted((a, b) -> a.path().compareTo(b.path()))
                .toList();
        PublishedPages pages = publisher.publishDocuments(new PublishDocumentsInput(input, docs, documentRevision));
        links = links.withConfluencePages(pages.pages());
        JiraSynced jira = publisher.syncJira(new SyncJiraInput(input, units, pages.pages()));
        links = links.withJira(jira.epicKey(), jira.tasks());
        audit("orchestrator", "DOCUMENTS_PUBLISHED", "revision " + documentRevision + ", " + pages.changed()
                + " page(s) changed, epic " + jira.epicKey());
        currentStep = null;
        state = JobState.AWAITING_DOCUMENT_APPROVAL;
        recordProgress();
        publishEvent(EventType.REQUIREMENT_GATHERING_COMPLETED, "revision " + documentRevision);
    }

    /**
     * Chờ duyệt. Mỗi chu kỳ nhắc không có tín hiệu → publish nhắc; quá tổng thời gian → FAILED.
     * Sau mỗi lần sửa theo góp ý, đồng hồ hết hạn tính lại từ đầu.
     */
    private void awaitDocumentApproval() {
        Duration interval = input.settings().approvalReminderInterval();
        long deadline = Workflow.currentTimeMillis() + input.settings().approvalTimeout().toMillis();
        state = JobState.AWAITING_DOCUMENT_APPROVAL;
        while (true) {
            long remaining = deadline - Workflow.currentTimeMillis();
            if (remaining <= 0) {
                throw ApplicationFailure.newNonRetryableFailure(
                        "document approval timed out after " + input.settings().approvalTimeout(), "APPROVAL_TIMEOUT");
            }
            Duration wait = Duration.ofMillis(Math.min(interval.toMillis(), remaining));
            boolean signalled = Workflow.await(wait, () -> !changeRequests.isEmpty() || approved());
            if (!signalled) {
                if (Workflow.currentTimeMillis() < deadline) {
                    publishEvent(EventType.APPROVAL_REMINDER, "documents");
                }
                continue;
            }
            if (!changeRequests.isEmpty()) {
                revise(changeRequests.poll());
                deadline = Workflow.currentTimeMillis() + input.settings().approvalTimeout().toMillis();
                continue;
            }
            audit(approval.approvedBy(), "DOCUMENTS_APPROVED", "revision " + documentRevision
                    + (approval.comment() == null ? "" : ": " + approval.comment()));
            return;
        }
    }

    private boolean approved() {
        return approval != null && approval.documentRevision() == documentRevision;
    }

    private void revise(DocumentChangeRequest req) {
        state = JobState.REVISING_DOCUMENTS;
        List<StageStep> steps = StageGraphs.topologicalOrder(graph.requirementGathering());
        Set<String> targets = new LinkedHashSet<>();
        for (StageStep s : steps) {
            boolean wanted = req.targetSteps().isEmpty() ? completed.contains(s.id()) : req.targetSteps().contains(s.id());
            if (wanted && s.isAgent()) {
                targets.add(s.id());
            }
        }
        if (targets.isEmpty()) {
            log.warn("change request targets no agent step: {}", req.targetSteps());
            audit(req.requestedBy(), "CHANGES_IGNORED", "no agent step among " + req.targetSteps());
            state = JobState.AWAITING_DOCUMENT_APPROVAL;
            return;
        }
        List<String> affected = StageGraphs.downstreamOf(graph, steps, targets);
        audit(req.requestedBy(), "CHANGES_REQUESTED", "revision " + documentRevision + " → steps " + affected
                + ": " + req.feedback());
        recordProgress();
        List<String> feedback = List.of(req.feedback());
        for (StageStep s : steps) {
            if (affected.contains(s.id()) && s.isAgent()) {
                runStep(s, feedback);
            }
        }
        documentRevision++;
        publishDocuments();
    }

    // ---------------------------------------------------------------- Construction

    /** M5: 3.1–3.6, LOCK, Cổng G, FIX, review PR. Hiện tại: giữ job ở CONSTRUCTION tới khi bị hủy. */
    private JobResult construction() {
        phase = JobPhase.CONSTRUCTION;
        state = JobState.CONSTRUCTION;
        currentStep = null;
        audit("orchestrator", "CONSTRUCTION_PENDING", "Construction is not implemented yet (M5)");
        recordProgress();
        Workflow.await(() -> false);
        throw new IllegalStateException("unreachable");
    }

    // ---------------------------------------------------------------- kết thúc job

    private JobResult cancelled() {
        String reason = cancelRequest != null ? cancelRequest.reason() : "workflow cancellation requested";
        String by = cancelRequest != null ? cancelRequest.requestedBy() : "temporal";
        state = JobState.CANCELLED;
        currentStep = null;
        audit(by, "CANCELLED", reason);
        // Scope chính đã bị hủy: dọn dẹp trong scope tách rời để activity vẫn chạy được.
        Workflow.newDetachedCancellationScope(this::recordProgressQuietly).run();
        return new JobResult(JobState.CANCELLED, links, null, reason);
    }

    private JobResult failed(String reason) {
        state = JobState.FAILED;
        failureReason = reason;
        audit("orchestrator", "FAILED", reason + (currentStep == null ? "" : " (step " + currentStep + ")"));
        currentStep = null;
        Workflow.newDetachedCancellationScope(() -> {
            recordProgressQuietly();
            try {
                publishEvent(EventType.JOB_FAILED, reason);
            } catch (TemporalFailure e) {
                log.error("cannot publish job.failed: {}", e.getMessage());
            }
        }).run();
        return new JobResult(JobState.FAILED, links, null, reason);
    }

    private static boolean isCancellation(Throwable e) {
        for (Throwable t = e; t != null; t = t.getCause()) {
            if (t instanceof CanceledFailure) {
                return true;
            }
        }
        return false;
    }

    private static String describe(TemporalFailure e) {
        Throwable root = e;
        while (root.getCause() != null) {
            root = root.getCause();
        }
        String msg = root instanceof ApplicationFailure af ? af.getOriginalMessage() : root.getMessage();
        return msg == null ? e.getClass().getSimpleName() : msg;
    }

    // ---------------------------------------------------------------- sổ sách

    private void audit(String actor, String action, String detail) {
        audit.add(new ProgressInput.AuditEntry(Instant.ofEpochMilli(Workflow.currentTimeMillis()), actor, action, detail));
    }

    private void recordProgress() {
        if (graph == null) {
            return;
        }
        List<ProgressInput.StepState> steps = new ArrayList<>();
        for (StageStep s : StageGraphs.topologicalOrder(graph.requirementGathering())) {
            String status = completed.contains(s.id()) ? "completed"
                    : skipped.contains(s.id()) ? "skipped"
                    : s.id().equals(currentStep) ? "running" : "pending";
            steps.add(new ProgressInput.StepState(s.id(), s.name(), status, runs.getOrDefault(s.id(), 0)));
        }
        String summary = facts.getOrDefault(Facts.WORKSPACE_TYPE, "?") + " · " + techStack;
        Map<String, ArtifactRef> refs = orchestrator.recordProgress(
                new ProgressInput(input, workspace, state, documentRevision, steps, audit, summary));
        workspace.putAll(refs);
    }

    private void recordProgressQuietly() {
        try {
            recordProgress();
        } catch (TemporalFailure e) {
            log.error("cannot record progress: {}", e.getMessage());
        }
    }

    private void publishEvent(EventType type, String detail) {
        int seq = eventSequence.merge(type, 1, Integer::sum);
        events.publishEvent(new AidlcEvent(AidlcEvent.deterministicId(input.jobId(), type, seq), type, input.orgId(),
                input.projectId(), input.jobId(), input.cycle(), input.requestedBy(), links, detail,
                Instant.ofEpochMilli(Workflow.currentTimeMillis())));
    }

    // ---------------------------------------------------------------- signal / query

    @Override
    public void approveDocuments(ApproveDocuments signal) {
        if (state != JobState.AWAITING_DOCUMENT_APPROVAL || signal.documentRevision() != documentRevision) {
            log.warn("ignoring approval of revision {} in state {} (current revision {})",
                    signal.documentRevision(), state, documentRevision);
            return;
        }
        approval = signal;
    }

    @Override
    public void requestDocumentChanges(DocumentChangeRequest signal) {
        if (state != JobState.AWAITING_DOCUMENT_APPROVAL && state != JobState.REVISING_DOCUMENTS) {
            log.warn("ignoring document change request in state {}", state);
            return;
        }
        changeRequests.add(signal);
    }

    @Override
    public void cancel(CancelRequest signal) {
        if (cancelRequest != null || state.isTerminal()) {
            return;
        }
        cancelRequest = signal;
        if (mainScope != null) {
            mainScope.cancel(signal.reason());
        }
    }

    @Override
    public void reviewResult(ReviewResult signal) {
        log.warn("reviewResult ignored: Construction is not implemented yet (state {})", state);
    }

    @Override
    public void resolveBlocked(ResolveBlocked signal) {
        log.warn("resolveBlocked ignored: job is not blocked (state {})", state);
    }

    @Override
    public JobStatus getStatus() {
        String jobId = input != null ? input.jobId() : Workflow.getInfo().getWorkflowId();
        List<UnitStatus> unitStatus = units.stream()
                .map(u -> new UnitStatus(u.id(), UnitStage.PENDING, null, 0, u.dependsOn()))
                .toList();
        return new JobStatus(jobId, state, phase, currentStep, completed, skipped, documentRevision, unitStatus, null,
                List.copyOf(workspace.values()), links, null, failureReason);
    }
}
