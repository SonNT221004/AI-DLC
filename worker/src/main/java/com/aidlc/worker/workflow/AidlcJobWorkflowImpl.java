package com.aidlc.worker.workflow;

import com.aidlc.contracts.event.AidlcEvent;
import com.aidlc.contracts.event.EventType;
import com.aidlc.contracts.report.FixRoute;
import com.aidlc.contracts.report.GateResult;
import com.aidlc.contracts.report.TriageEntry;
import com.aidlc.contracts.stagegraph.StageGraph;
import com.aidlc.contracts.stagegraph.StageGraphs;
import com.aidlc.contracts.stagegraph.StageStep;
import com.aidlc.contracts.workflow.AidlcJobWorkflow;
import com.aidlc.contracts.workflow.ArtifactRef;
import com.aidlc.contracts.workflow.GateStatus;
import com.aidlc.contracts.workflow.JobInput;
import com.aidlc.contracts.workflow.JobLinks;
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
import com.aidlc.contracts.workflow.signal.DocumentChangeRequest;
import com.aidlc.contracts.workflow.signal.ResolveBlocked;
import com.aidlc.contracts.workflow.signal.ReviewResult;
import com.aidlc.contracts.workflow.signal.ReviewRoute;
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
import com.aidlc.worker.construction.ConstructionActivities;
import com.aidlc.worker.construction.ConstructionActivities.PullRequestInfo;
import com.aidlc.worker.construction.ConstructionActivities.TriageOutcome;
import com.aidlc.worker.construction.ConstructionActivitiesImpl;
import com.aidlc.worker.construction.DefectTriager;
import com.aidlc.worker.construction.QualityGate;
import com.aidlc.worker.stagegraph.ConditionEvaluator;
import com.aidlc.worker.stagegraph.Facts;
import com.aidlc.worker.stagegraph.UnitSpec;
import io.temporal.api.enums.v1.ParentClosePolicy;
import io.temporal.failure.ActivityFailure;
import io.temporal.failure.ApplicationFailure;
import io.temporal.failure.CanceledFailure;
import io.temporal.failure.TemporalFailure;
import io.temporal.workflow.Async;
import io.temporal.workflow.CancellationScope;
import io.temporal.workflow.ChildWorkflowCancellationType;
import io.temporal.workflow.ChildWorkflowOptions;
import io.temporal.workflow.Promise;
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
import java.util.TreeMap;
import java.util.function.Supplier;
import org.slf4j.Logger;

/**
 * Workflow một job AIDLC.
 *
 * <p>Requirement Gathering: đọc stage graph (activity, nên giá trị nằm trong history), chạy lần lượt
 * 0.1 → 2.8 theo {@code after}, bỏ bước có điều kiện sai; đẩy tài liệu lên Confluence, đồng bộ Jira,
 * publish {@code requirement_gathering.completed}; rồi chờ duyệt (nhắc lại theo chu kỳ, hết hạn → FAILED).
 * Góp ý → chạy lại bước được nhắm và các bước phía sau dùng output của nó, đẩy lại (idempotent).
 *
 * <p>Construction (tài liệu BDD): mỗi unit một workflow con {@link UnitPipelineWorkflow}, chạy khi các unit
 * nó phụ thuộc đã commit, tối đa {@code maxParallelUnits} cùng lúc. Đủ unit → 3.6 trên đầu branch job →
 * Cổng G. Không đạt → FIX: phân loại lỗi, chạy lại unit theo tuyến (3.5a / 3.5b / 3.1 + LOCK mới), lặp;
 * cùng một lỗi quá {@code maxFixAttemptsPerDefect} lượt → BLOCKED chờ con người. Đạt → mở/cập nhật PR,
 * publish {@code development.completed}, chờ review: duyệt → signoff + tag → COMPLETED; yêu cầu sửa →
 * 3.5a (code) hoặc 3.1 (design) rồi lại 3.6 → G → cùng PR; bỏ → NEEDS_NEW_CYCLE.
 *
 * <p>Code ở đây phải tất định: không I/O, không đồng hồ hệ thống, chỉ map có thứ tự.
 */
public class AidlcJobWorkflowImpl implements AidlcJobWorkflow {

    private static final Logger log = Workflow.getLogger(AidlcJobWorkflowImpl.class);

    static final String PUBLISH_STEP = "PUBLISH";
    static final String QA_STEP = "3.6";
    static final String GATE_STEP = "GATE";
    static final String FIX_STEP = "FIX";
    static final String PR_STEP = "PR";
    static final String SIGNOFF_STEP = "SIGNOFF";
    static final String DOCS_PREFIX = "aidlc-docs/";

    private final OrchestratorActivities orchestrator =
            Workflow.newActivityStub(OrchestratorActivities.class, ActivityPolicies.ORCHESTRATOR);
    private final AgentActivities agents = Workflow.newActivityStub(AgentActivities.class, ActivityPolicies.AGENT);
    private final PublishActivities publisher = Workflow.newActivityStub(PublishActivities.class, ActivityPolicies.PUBLISH);
    private final EventActivities events = Workflow.newActivityStub(EventActivities.class, ActivityPolicies.EVENTS);
    private final ConstructionActivities construction =
            Workflow.newActivityStub(ConstructionActivities.class, ActivityPolicies.CONSTRUCTION);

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

    // Construction
    private final Map<String, UnitStatus> unitStatus = new LinkedHashMap<>();
    private final Map<String, Integer> unitRounds = new LinkedHashMap<>();
    private final Map<String, Map<String, Integer>> unitRuns = new LinkedHashMap<>();
    private int fixRound;
    private Boolean gatePassed;
    private String gateSha;
    private List<String> gateReasons = List.of();
    private final Map<String, Integer> defectAttempts = new LinkedHashMap<>();
    private String blockedReason;
    private ResolveBlocked blockedResolution;
    private final Deque<ReviewResult> reviews = new ArrayDeque<>();
    private final Set<String> seenDeliveries = new LinkedHashSet<>();
    private String headSha;
    private PullRequestInfo pullRequest;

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

    /** Chạy một bước cấp job (RG hoặc 3.6). */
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
        StepRunInput in = new StepRunInput(input, step, null, workspace, facts, techStack, feedback, revision,
                graph.inputAliases());
        StepOutcome out = step.isAgent() ? agents.runAgentStep(in) : orchestrator.runCodeStep(in);
        for (ArtifactRef ref : out.outputs()) {
            workspace.put(ref.path(), ref);
        }
        facts.putAll(new TreeMap<>(out.facts()));
        if (!out.techStack().isEmpty()) {
            techStack = new TreeMap<>(out.techStack());
        }
        if (!out.units().isEmpty()) {
            units = out.units();
        }
        runs.put(step.id(), revision + 1);
        markCompleted(step.id());
        currentStep = null;
    }

    private void markCompleted(String id) {
        skipped.remove(id);
        if (!completed.contains(id)) {
            completed.add(id);
        }
    }

    private void markSkipped(String id) {
        completed.remove(id);
        if (!skipped.contains(id)) {
            skipped.add(id);
        }
    }

    /** Đẩy toàn bộ tài liệu lên Confluence, đồng bộ Jira, ghi trạng thái, publish event. */
    private void publishDocuments() {
        currentStep = PUBLISH_STEP;
        PublishedPages pages = publisher.publishDocuments(new PublishDocumentsInput(input, documents(), documentRevision));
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

    /** Tài liệu (không gồm code) theo thứ tự đường dẫn. */
    private List<ArtifactRef> documents() {
        return workspace.values().stream()
                .filter(r -> r.path().startsWith(DOCS_PREFIX))
                .sorted((a, b) -> a.path().compareTo(b.path()))
                .toList();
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
            // Bước CODE phía sau (2.8c) cũng chạy lại; giai đoạn 0 không bao giờ nằm phía sau bước agent.
            if (affected.contains(s.id())) {
                runStep(s, s.isAgent() ? feedback : List.of());
            }
        }
        documentRevision++;
        publishDocuments();
    }

    // ---------------------------------------------------------------- Construction

    private JobResult construction() {
        phase = JobPhase.CONSTRUCTION;
        state = JobState.CONSTRUCTION;
        currentStep = null;
        if (input.repository() == null) {
            throw Failures.config("project has no GitHub repository; Construction needs one");
        }
        if (units.isEmpty()) {
            throw ApplicationFailure.newNonRetryableFailure("no unit of work after Requirement Gathering", Failures.INVALID_GRAPH);
        }
        for (String id : List.of(QA_STEP, GATE_STEP, FIX_STEP, PR_STEP, SIGNOFF_STEP)) {
            if (graph.construction().once().stream().noneMatch(s -> s.id().equals(id))) {
                throw ApplicationFailure.newNonRetryableFailure("stage graph has no construction step " + id,
                        Failures.INVALID_GRAPH);
            }
        }
        for (UnitSpec u : units) {
            unitStatus.put(u.id(), new UnitStatus(u.id(), UnitStage.PENDING, null, 0, u.dependsOn()));
        }
        audit("orchestrator", "CONSTRUCTION_STARTED", units.size() + " unit(s), branch "
                + RepositoryRef.jobBranch(input.jobId()));
        recordProgress();

        Map<String, List<String>> full = new LinkedHashMap<>();
        units.forEach(u -> full.put(u.id(), List.of()));
        buildUnits(full, List.of());

        while (true) {
            qualityLoop();
            openPullRequest();
            ReviewResult review = awaitReview();
            switch (review.decision()) {
                case APPROVED -> {
                    return approve(review);
                }
                case ABANDON -> {
                    return abandon(review);
                }
                case CHANGES_REQUESTED -> {
                    String entry = review.route() == ReviewRoute.DESIGN ? "3.1" : "3.5a";
                    List<String> targets = unitIds().stream().filter(review.unitIds()::contains).toList();
                    Map<String, List<String>> plan = new LinkedHashMap<>();
                    (targets.isEmpty() ? unitIds() : targets).forEach(u -> plan.put(u, List.of(entry)));
                    String comment = review.comment() == null || review.comment().isBlank() ? "(không có nhận xét)" : review.comment();
                    buildUnits(plan, List.of("Review PR (" + review.reviewer() + ", " + review.route() + "): " + comment));
                }
            }
        }
    }

    private List<String> unitIds() {
        return units.stream().map(UnitSpec::id).toList();
    }

    /**
     * Chạy pipeline cho các unit trong {@code plan} (unit → bước bắt đầu; rỗng = toàn bộ) theo DAG phụ thuộc.
     * Unit ngoài plan coi như đã xong.
     */
    private void buildUnits(Map<String, List<String>> plan, List<String> feedback) {
        state = JobState.CONSTRUCTION;
        currentStep = null;
        int maxParallel = input.settings().maxParallelUnits();
        List<UnitSpec> pending = new ArrayList<>(units.stream().filter(u -> plan.containsKey(u.id())).toList());
        Set<String> finished = new LinkedHashSet<>(unitIds());
        finished.removeAll(plan.keySet());
        Map<String, Promise<UnitPipelineWorkflow.Result>> runningUnits = new LinkedHashMap<>();
        while (!pending.isEmpty() || !runningUnits.isEmpty()) {
            for (UnitSpec u : new ArrayList<>(pending)) {
                if (runningUnits.size() >= maxParallel) {
                    break;
                }
                if (finished.containsAll(u.dependsOn())) {
                    pending.remove(u);
                    runningUnits.put(u.id(), startUnit(u, plan.get(u.id()), feedback));
                }
            }
            if (runningUnits.isEmpty()) {
                throw ApplicationFailure.newNonRetryableFailure("units " + pending.stream().map(UnitSpec::id).toList()
                        + " wait for dependencies that never finish", Failures.INVALID_GRAPH);
            }
            Promise.anyOf(new ArrayList<>(runningUnits.values())).get();
            for (var e : new ArrayList<>(runningUnits.entrySet())) {
                if (e.getValue().isCompleted()) {
                    applyUnit(e.getValue().get());
                    finished.add(e.getKey());
                    runningUnits.remove(e.getKey());
                }
            }
        }
    }

    private Promise<UnitPipelineWorkflow.Result> startUnit(UnitSpec u, List<String> entrySteps, List<String> feedback) {
        int round = unitRounds.merge(u.id(), 1, Integer::sum);
        UnitPipelineWorkflow child = Workflow.newChildWorkflowStub(UnitPipelineWorkflow.class,
                ChildWorkflowOptions.newBuilder()
                        .setWorkflowId(input.jobId() + "-" + u.id() + "-r" + round)
                        .setParentClosePolicy(ParentClosePolicy.PARENT_CLOSE_POLICY_TERMINATE)
                        .setCancellationType(ChildWorkflowCancellationType.TRY_CANCEL)
                        .build());
        UnitStatus current = unitStatus.get(u.id());
        unitStatus.put(u.id(), new UnitStatus(u.id(), entrySteps.isEmpty() || entrySteps.contains("3.1")
                ? UnitStage.DESIGNING : UnitStage.IMPLEMENTING, null, current.lockVersion(), u.dependsOn()));
        var childInput = new UnitPipelineWorkflow.Input(input, u, graph.construction().perUnit(), graph.inputAliases(),
                entrySteps, List.copyOf(workspace.values()), new LinkedHashMap<>(facts), techStack, feedback,
                unitRuns.getOrDefault(u.id(), Map.of()), current.lockVersion(), links.jiraTasks().get(u.id()), round);
        audit("orchestrator", "UNIT_SCHEDULED", u.id() + " round " + round
                + (entrySteps.isEmpty() ? " (full pipeline)" : " from " + entrySteps));
        return Async.function(child::run, childInput);
    }

    private void applyUnit(UnitPipelineWorkflow.Result r) {
        r.outputs().forEach(ref -> workspace.put(ref.path(), ref));
        if (!r.techStack().isEmpty()) {
            techStack = new TreeMap<>(r.techStack());
        }
        unitRuns.put(r.unitId(), new LinkedHashMap<>(r.runs()));
        UnitStatus before = unitStatus.get(r.unitId());
        unitStatus.put(r.unitId(), new UnitStatus(r.unitId(), UnitStage.COMMITTED, null, r.lockVersion(), before.dependsOn()));
        r.completed().forEach(s -> markCompleted(r.unitId() + "/" + s));
        r.skipped().forEach(s -> markSkipped(r.unitId() + "/" + s));
        audit.addAll(r.audit());
        recordProgress();
    }

    /** 3.6 → Cổng G; không đạt → FIX (và BLOCKED khi quá lượt) → chạy lại unit → lặp tới khi đạt. */
    private void qualityLoop() {
        StageStep qa = graph.step(QA_STEP).orElseThrow();
        List<String> qaFeedback = List.of();
        while (true) {
            state = JobState.CONSTRUCTION;
            currentStep = QA_STEP;
            headSha = construction.branchHead(input);
            facts.put(Facts.COMMIT_SHA, headSha);
            runStep(qa, qaFeedback);

            currentStep = GATE_STEP;
            String dir = ConstructionActivitiesImpl.BUILD_AND_TEST;
            List<ArtifactRef> thresholds = workspace.values().stream()
                    .filter(r -> r.path().endsWith("/nfr-requirements/qa-thresholds.json"))
                    .sorted((a, b) -> a.path().compareTo(b.path()))
                    .toList();
            GateResult gate = construction.evaluateQualityGate(new ConstructionActivities.GateInput(input, headSha,
                    workspace.get(dir + QualityGate.QA_REPORT), workspace.get(dir + QualityGate.COVERAGE_REPORT),
                    workspace.get(dir + QualityGate.SECURITY_REPORT), thresholds));
            gatePassed = gate.passed();
            gateSha = gate.commitSha();
            gateReasons = gate.reasons();
            markCompleted(GATE_STEP);
            if (gate.passed()) {
                audit("orchestrator", "GATE_PASSED", "commit " + headSha + " after " + fixRound + " fix round(s)");
                currentStep = null;
                recordProgress();
                return;
            }
            fixRound++;
            audit("orchestrator", "GATE_FAILED", "commit " + headSha + ": " + gate.reasons());

            currentStep = FIX_STEP;
            TriageOutcome t = construction.triageDefects(new ConstructionActivities.TriageInput(input, fixRound, headSha,
                    gate.defects(), new LinkedHashMap<>(defectAttempts), input.settings().maxFixAttemptsPerDefect(),
                    workspace.get(ConstructionActivitiesImpl.TRIAGE_FILE)));
            workspace.put(t.ref().path(), t.ref());
            for (TriageEntry e : t.triage().entries()) {
                defectAttempts.put(e.defect().key(), e.attempt());
            }
            markCompleted(FIX_STEP);
            List<String> feedback = new ArrayList<>();
            for (TriageEntry e : t.triage().entries()) {
                feedback.add("[" + e.defect().category() + "] " + e.defect().key() + ": " + e.defect().message()
                        + " (lượt " + e.attempt() + ")");
            }
            Map<String, Set<FixRoute>> routes = DefectTriager.routesByUnit(t.triage().entries(), unitIds());
            audit("orchestrator", "DEFECTS_TRIAGED", "round " + fixRound + ": " + describeRoutes(routes));
            recordProgress();

            if (t.triage().blocked()) {
                ResolveBlocked resolution = awaitBlocked(t.triage().blockedDefects());
                if (resolution.action() == BlockedAction.ABORT) {
                    throw ApplicationFailure.newNonRetryableFailure("blocked job aborted by " + resolution.resolvedBy()
                            + (resolution.guidance() == null ? "" : ": " + resolution.guidance()), "BLOCKED_ABORTED");
                }
                t.triage().blockedDefects().forEach(defectAttempts::remove);
                if (resolution.action() == BlockedAction.REROUTE) {
                    Map<String, Set<FixRoute>> rerouted = new LinkedHashMap<>();
                    (routes.isEmpty() ? unitIds() : List.copyOf(routes.keySet()))
                            .forEach(u -> rerouted.put(u, Set.of(resolution.route())));
                    routes = rerouted;
                }
                if (resolution.guidance() != null && !resolution.guidance().isBlank()) {
                    feedback.add("Hướng dẫn của " + resolution.resolvedBy() + ": " + resolution.guidance());
                }
            }
            Map<String, List<String>> plan = new LinkedHashMap<>();
            routes.forEach((u, r) -> plan.put(u, List.copyOf(DefectTriager.entrySteps(r))));
            if (plan.isEmpty()) {
                // Lỗi chỉ cần 3.6 chạy lại (không có unit nào phải sửa).
                qaFeedback = feedback;
                continue;
            }
            qaFeedback = List.of();
            buildUnits(plan, feedback);
        }
    }

    private static String describeRoutes(Map<String, Set<FixRoute>> routes) {
        List<String> parts = new ArrayList<>();
        routes.forEach((u, r) -> parts.add(u + " → " + DefectTriager.entrySteps(r)));
        return String.join(", ", parts);
    }

    private ResolveBlocked awaitBlocked(List<String> defectKeys) {
        state = JobState.BLOCKED;
        currentStep = null;
        blockedResolution = null;
        blockedReason = "defect(s) " + defectKeys + " still failing after " + input.settings().maxFixAttemptsPerDefect()
                + " fix attempt(s)";
        audit("orchestrator", "BLOCKED", blockedReason);
        recordProgress();
        publishEvent(EventType.JOB_BLOCKED, blockedReason);
        awaitHuman(() -> blockedResolution != null, "blocked", "BLOCKED_TIMEOUT");
        ResolveBlocked r = blockedResolution;
        blockedResolution = null;
        blockedReason = null;
        state = JobState.CONSTRUCTION;
        audit(r.resolvedBy(), "BLOCKED_RESOLVED", r.action() + (r.route() == null ? "" : " → " + r.route())
                + (r.guidance() == null ? "" : ": " + r.guidance()));
        return r;
    }

    /** Chờ con người: nhắc mỗi chu kỳ ({@code detail} của event nhắc), quá {@code approvalTimeout} → FAILED. */
    private void awaitHuman(Supplier<Boolean> condition, String detail, String timeoutType) {
        Duration interval = input.settings().approvalReminderInterval();
        long deadline = Workflow.currentTimeMillis() + input.settings().approvalTimeout().toMillis();
        while (true) {
            long remaining = deadline - Workflow.currentTimeMillis();
            if (remaining <= 0) {
                throw ApplicationFailure.newNonRetryableFailure(
                        detail + " wait timed out after " + input.settings().approvalTimeout(), timeoutType);
            }
            if (Workflow.await(Duration.ofMillis(Math.min(interval.toMillis(), remaining)), condition::get)) {
                return;
            }
            if (Workflow.currentTimeMillis() < deadline) {
                publishEvent(EventType.APPROVAL_REMINDER, detail);
            }
        }
    }

    /** Cổng G đạt: đẩy tài liệu Construction lên Confluence, mở/cập nhật PR, chờ review. */
    private void openPullRequest() {
        currentStep = PR_STEP;
        publishConstructionDocuments();
        List<ArtifactRef> reports = documents().stream()
                .filter(r -> r.path().startsWith(ConstructionActivitiesImpl.BUILD_AND_TEST))
                .toList();
        PullRequestInfo pr = construction.openPullRequest(new ConstructionActivities.PullRequestInput(input, headSha,
                fixRound, links, unitIds(), reports));
        pullRequest = pr;
        links = links.withPullRequest(RepositoryRef.jobBranch(input.jobId()), pr.url());
        markCompleted(PR_STEP);
        audit("orchestrator", pr.created() ? "PULL_REQUEST_OPENED" : "PULL_REQUEST_UPDATED",
                "#" + pr.number() + " " + pr.url() + " @ " + headSha);
        currentStep = null;
        state = JobState.AWAITING_PR_REVIEW;
        recordProgress();
        publishEvent(EventType.DEVELOPMENT_COMPLETED, "PR #" + pr.number() + " @ " + headSha + ", " + fixRound + " fix round(s)");
    }

    private void publishConstructionDocuments() {
        PublishedPages pages = publisher.publishDocuments(new PublishDocumentsInput(input, documents(), documentRevision));
        links = links.withConfluencePages(pages.pages());
    }

    private ReviewResult awaitReview() {
        state = JobState.AWAITING_PR_REVIEW;
        awaitHuman(() -> !reviews.isEmpty(), "pull-request", "REVIEW_TIMEOUT");
        ReviewResult r = reviews.poll();
        // Review đến cùng lúc sau review đầu tiên áp cho bản PR cũ: bỏ.
        while (!reviews.isEmpty()) {
            ReviewResult extra = reviews.poll();
            audit(extra.reviewer(), "REVIEW_IGNORED", extra.decision() + " (" + extra.deliveryId() + ")");
        }
        audit(r.reviewer(), "REVIEW_" + r.decision(), (r.route() == null ? "" : r.route() + " ")
                + "via " + r.source() + (r.comment() == null ? "" : ": " + r.comment()));
        return r;
    }

    private JobResult approve(ReviewResult review) {
        currentStep = SIGNOFF_STEP;
        var s = construction.signOff(new ConstructionActivities.SignoffInput(input, review, headSha, pullRequest, links,
                workspace.get(ConstructionActivitiesImpl.SIGNOFF_FILE), now().toString()));
        workspace.put(s.signoff().path(), s.signoff());
        publishConstructionDocuments();
        markCompleted(SIGNOFF_STEP);
        currentStep = null;
        state = JobState.COMPLETED;
        audit(review.reviewer(), "COMPLETED", "tag " + s.tag() + " on " + headSha);
        recordProgress();
        return new JobResult(JobState.COMPLETED, links, s.tag(), null);
    }

    private JobResult abandon(ReviewResult review) {
        state = JobState.NEEDS_NEW_CYCLE;
        currentStep = null;
        String reason = "abandoned by " + review.reviewer() + (review.comment() == null ? "" : ": " + review.comment());
        audit(review.reviewer(), "ABANDONED", reason);
        recordProgress();
        return new JobResult(JobState.NEEDS_NEW_CYCLE, links, null, reason);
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

    private Instant now() {
        return Instant.ofEpochMilli(Workflow.currentTimeMillis());
    }

    private void audit(String actor, String action, String detail) {
        audit.add(new ProgressInput.AuditEntry(now(), actor, action, detail));
    }

    private void recordProgress() {
        if (graph == null) {
            return;
        }
        List<ProgressInput.StepState> steps = new ArrayList<>();
        for (StageStep s : StageGraphs.topologicalOrder(graph.requirementGathering())) {
            steps.add(new ProgressInput.StepState(s.id(), s.name(), status(s.id()), runs.getOrDefault(s.id(), 0)));
        }
        if (phase == JobPhase.CONSTRUCTION) {
            List<StageStep> perUnit = StageGraphs.topologicalOrder(graph.construction().perUnit());
            for (UnitSpec u : units) {
                UnitStatus us = unitStatus.get(u.id());
                Map<String, Integer> ur = unitRuns.getOrDefault(u.id(), Map.of());
                for (StageStep s : perUnit) {
                    String id = u.id() + "/" + s.id();
                    String st = status(id);
                    if ("pending".equals(st) && us != null && us.currentStep() != null
                            && List.of(us.currentStep().split(",")).contains(s.id())) {
                        st = "running";
                    }
                    steps.add(new ProgressInput.StepState(id, s.name(), st, ur.getOrDefault(s.id(), 0)));
                }
            }
            for (StageStep s : StageGraphs.topologicalOrder(graph.construction().once())) {
                steps.add(new ProgressInput.StepState(s.id(), s.name(), status(s.id()),
                        QA_STEP.equals(s.id()) ? runs.getOrDefault(s.id(), 0) : 0));
            }
        }
        String summary = facts.getOrDefault(Facts.WORKSPACE_TYPE, "?") + " · " + techStack;
        Map<String, ArtifactRef> refs = orchestrator.recordProgress(
                new ProgressInput(input, workspace, state, documentRevision, steps, audit, summary));
        workspace.putAll(new TreeMap<>(refs));
    }

    private String status(String id) {
        return completed.contains(id) ? "completed"
                : skipped.contains(id) ? "skipped"
                : id.equals(currentStep) ? "running" : "pending";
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
        String eventId = AidlcEvent.deterministicId(input.jobId(), type, seq);
        try {
            events.publishEvent(new AidlcEvent(eventId, type, input.orgId(), input.projectId(), input.jobId(),
                    input.cycle(), input.requestedBy(), links, detail, now()));
        } catch (ActivityFailure e) {
            if (isCancellation(e)) {
                throw e;
            }
            // Thông báo không được làm hỏng job: đã thử lại 1 giờ (ActivityPolicies.EVENTS), ghi lại rồi chạy tiếp.
            log.error("event {} not published: {}", eventId, describe(e));
            audit("orchestrator", "EVENT_NOT_PUBLISHED", eventId + ": " + describe(e));
        }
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
        if (!seenDeliveries.add(signal.deliveryId())) {
            log.info("duplicate review delivery {} ignored", signal.deliveryId());
            return;
        }
        if (state != JobState.AWAITING_PR_REVIEW) {
            log.warn("ignoring review {} in state {}", signal.decision(), state);
            return;
        }
        reviews.add(signal);
    }

    @Override
    public void resolveBlocked(ResolveBlocked signal) {
        if (state != JobState.BLOCKED || blockedResolution != null) {
            log.warn("resolveBlocked ignored: job is not blocked (state {})", state);
            return;
        }
        blockedResolution = signal;
    }

    @Override
    public void unitProgress(UnitStatus status) {
        UnitStatus current = unitStatus.get(status.unitId());
        if (current == null || state.isTerminal()) {
            return;
        }
        unitStatus.put(status.unitId(), status);
    }

    @Override
    public JobStatus getStatus() {
        String jobId = input != null ? input.jobId() : Workflow.getInfo().getWorkflowId();
        List<UnitStatus> unitList = unitStatus.isEmpty()
                ? units.stream().map(u -> new UnitStatus(u.id(), UnitStage.PENDING, null, 0, u.dependsOn())).toList()
                : List.copyOf(unitStatus.values());
        return new JobStatus(jobId, state, phase, currentStep, completed, skipped, documentRevision, unitList,
                new GateStatus(fixRound, gatePassed, gateSha, gateReasons), List.copyOf(workspace.values()), links,
                blockedReason, failureReason);
    }
}
