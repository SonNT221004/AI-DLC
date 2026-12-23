package com.aidlc.worker.workflow;

import com.aidlc.contracts.stagegraph.StageGraphs;
import com.aidlc.contracts.stagegraph.StageStep;
import com.aidlc.contracts.workflow.AidlcJobWorkflow;
import com.aidlc.contracts.workflow.ArtifactRef;
import com.aidlc.contracts.workflow.UnitStage;
import com.aidlc.contracts.workflow.UnitStatus;
import com.aidlc.worker.activity.AgentActivities;
import com.aidlc.worker.activity.Failures;
import com.aidlc.worker.activity.ProgressInput;
import com.aidlc.worker.activity.StepOutcome;
import com.aidlc.worker.activity.StepRunInput;
import com.aidlc.worker.construction.ConstructionActivities;
import com.aidlc.worker.construction.ConstructionActivities.LockResult;
import com.aidlc.worker.construction.VersionLocker;
import com.aidlc.worker.stagegraph.ConditionEvaluator;
import com.aidlc.worker.stagegraph.Facts;
import com.aidlc.worker.stagegraph.StepSets;
import io.temporal.failure.ApplicationFailure;
import io.temporal.workflow.Async;
import io.temporal.workflow.CompletablePromise;
import io.temporal.workflow.Promise;
import io.temporal.workflow.SignalExternalWorkflowException;
import io.temporal.workflow.Workflow;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import org.slf4j.Logger;

/**
 * Pipeline một unit. Các bước chạy song song khi {@code after} cho phép (fork/join bằng {@link Async}).
 * Workflow thread của Temporal chạy lần lượt, nên các nhánh dùng chung map mà không cần khóa; mỗi bước agent
 * nhận bản sao workspace lúc bắt đầu, nên 3.5a và 3.5b không thấy file của nhau (workspace riêng).
 */
public class UnitPipelineWorkflowImpl implements UnitPipelineWorkflow {

    private static final Logger log = Workflow.getLogger(UnitPipelineWorkflowImpl.class);

    static final String LOCK = "LOCK";
    static final String COMMIT = "COMMIT";
    static final Set<String> DESIGN_STEPS = Set.of("3.1", "3.2", "3.3");
    static final Set<String> IMPLEMENTATION_STEPS = Set.of("3.5a", "3.5b");

    private final AgentActivities agents = Workflow.newActivityStub(AgentActivities.class, ActivityPolicies.AGENT);
    private final ConstructionActivities construction =
            Workflow.newActivityStub(ConstructionActivities.class, ActivityPolicies.CONSTRUCTION);

    private Input in;
    private List<StageStep> steps;
    private final Map<String, ArtifactRef> workspace = new LinkedHashMap<>();
    private final Map<String, ArtifactRef> initial = new LinkedHashMap<>();
    private final Map<String, Object> facts = new LinkedHashMap<>();
    private Map<String, String> techStack;
    private Map<String, String> decidedTechStack = Map.of();
    private final Map<String, Integer> runs = new LinkedHashMap<>();
    private final List<String> completed = new ArrayList<>();
    private final List<String> skipped = new ArrayList<>();
    private final List<String> stale = new ArrayList<>();
    private final List<ProgressInput.AuditEntry> audit = new ArrayList<>();
    private final Set<String> running = new LinkedHashSet<>();
    private int lockVersion;
    private String commitSha;

    @Override
    public Result run(Input input) {
        this.in = input;
        this.steps = StageGraphs.topologicalOrder(input.steps());
        input.workspace().forEach(r -> workspace.put(r.path(), r));
        initial.putAll(workspace);
        facts.putAll(input.facts());
        facts.put(Facts.MAX_CODE_TEST_ROUNDS, input.job().settings().maxCodeTestRounds());
        techStack = new TreeMap<>(input.techStack());
        runs.putAll(input.runs());
        lockVersion = input.lockVersion();

        List<String> toRun = input.entrySteps().isEmpty()
                ? steps.stream().map(StageStep::id).toList()
                : StepSets.withDescendants(steps, new LinkedHashSet<>(input.entrySteps()));
        audit("UNIT_STARTED", unitId() + " round " + input.round() + ": " + toRun
                + (input.feedback().isEmpty() ? "" : " · feedback: " + String.join(" | ", input.feedback())));
        if (input.jiraTask() != null) {
            construction.transitionIssues(new ConstructionActivities.JiraTransitionInput(input.job(),
                    List.of(input.jiraTask()), "In Progress"));
        }

        Map<String, Promise<Void>> done = new LinkedHashMap<>();
        for (StageStep s : steps) {
            List<Promise<Void>> deps = s.after().stream().map(done::get).toList();
            if (!toRun.contains(s.id())) {
                CompletablePromise<Void> kept = Workflow.newPromise();
                kept.complete(null);
                done.put(s.id(), kept);
                continue;
            }
            done.put(s.id(), Async.procedure(() -> {
                Promise.allOf(deps).get();
                execute(s, input.feedback());
            }));
        }
        Promise.allOf(new ArrayList<>(done.values())).get();

        List<ArtifactRef> outputs = new ArrayList<>();
        workspace.forEach((path, ref) -> {
            if (!ref.equals(initial.get(path))) {
                outputs.add(ref);
            }
        });
        return new Result(unitId(), outputs, lockVersion, commitSha, decidedTechStack, completed, skipped, runs, stale, audit);
    }

    private String unitId() {
        return in.unit().id();
    }

    private void execute(StageStep s, List<String> feedback) {
        boolean enabled;
        try {
            enabled = ConditionEvaluator.test(s.condition(), facts);
        } catch (IllegalArgumentException e) {
            throw ApplicationFailure.newNonRetryableFailure("step " + s.id() + " condition: " + e.getMessage(),
                    Failures.INVALID_GRAPH);
        }
        if (!enabled) {
            completed.remove(s.id());
            if (!skipped.contains(s.id())) {
                skipped.add(s.id());
            }
            return;
        }
        running.add(s.id());
        report(stage(s.id()));
        if (s.isAgent()) {
            runAgent(s, feedback);
        } else if (LOCK.equals(s.id())) {
            lock();
        } else if (COMMIT.equals(s.id())) {
            commit();
        } else {
            throw ApplicationFailure.newNonRetryableFailure("no code handler for per-unit step " + s.id(), Failures.INVALID_GRAPH);
        }
        running.remove(s.id());
        skipped.remove(s.id());
        if (!completed.contains(s.id())) {
            completed.add(s.id());
        }
    }

    private void runAgent(StageStep s, List<String> feedback) {
        int revision = runs.getOrDefault(s.id(), 0);
        StepRunInput ri = new StepRunInput(in.job(), s, unitId(), new LinkedHashMap<>(workspace), facts, techStack,
                feedback, revision, in.inputAliases());
        StepOutcome out = agents.runAgentStep(ri);
        out.outputs().forEach(r -> workspace.put(r.path(), r));
        if (!out.techStack().isEmpty()) {
            techStack = new TreeMap<>(out.techStack());
            decidedTechStack = techStack;
        }
        runs.put(s.id(), revision + 1);
    }

    /** LOCK; đối chiếu không đạt → chạy lại bước thiết kế gây lỗi (kèm lỗi làm góp ý), tối đa maxFixAttemptsPerDefect lần. */
    private void lock() {
        int max = in.job().settings().maxFixAttemptsPerDefect();
        for (int attempt = 1; ; attempt++) {
            List<ArtifactRef> files = new ArrayList<>();
            List<ArtifactRef> staleCandidates = new ArrayList<>();
            for (ArtifactRef r : workspace.values()) {
                if (unitId().equals(r.unitId()) && DESIGN_STEPS.contains(r.stepId())) {
                    files.add(r);
                } else if (unitId().equals(r.unitId()) && IMPLEMENTATION_STEPS.contains(r.stepId())
                        || "3.6".equals(r.stepId())) {
                    staleCandidates.add(r);
                }
            }
            LockResult r = construction.lockUnitVersion(new ConstructionActivities.LockInput(in.job(), unitId(), files,
                    workspace.get(VersionLocker.lockPath(unitId())), staleCandidates,
                    Instant.ofEpochMilli(Workflow.currentTimeMillis()).toString()));
            if (r.accepted()) {
                workspace.put(r.lock().path(), r.lock());
                boolean bumped = r.version() != lockVersion;
                lockVersion = r.version();
                stale.addAll(r.stale());
                audit(bumped ? "LOCKED" : "LOCK_UNCHANGED", unitId() + " v" + lockVersion
                        + (r.stale().isEmpty() ? "" : "; stale: " + r.stale()));
                report(UnitStage.LOCKING);
                return;
            }
            List<String> problems = r.problems().stream().map(p -> p.stepId() + ": " + p.message()).toList();
            audit("LOCK_REJECTED", unitId() + " attempt " + attempt + ": " + problems);
            if (attempt >= max) {
                throw ApplicationFailure.newNonRetryableFailure("unit " + unitId() + ": version lock rejected " + attempt
                        + " time(s): " + problems, "LOCK_REJECTED");
            }
            Set<String> redo = new LinkedHashSet<>();
            r.problems().forEach(p -> redo.add(p.stepId()));
            List<StageStep> design = steps.stream().filter(st -> DESIGN_STEPS.contains(st.id())).toList();
            for (String id : StepSets.withDescendants(design, redo)) {
                StageStep st = design.stream().filter(x -> x.id().equals(id)).findFirst().orElseThrow();
                execute(st, problems);
            }
            running.add(LOCK);
            report(UnitStage.LOCKING);
        }
    }

    private void commit() {
        List<ArtifactRef> files = workspace.values().stream()
                .filter(r -> unitId().equals(r.unitId()))
                .sorted((a, b) -> a.path().compareTo(b.path()))
                .toList();
        String message = "AIDLC " + in.job().jobId() + ": unit " + unitId() + " (lock v" + lockVersion
                + ", round " + in.round() + ")";
        var c = construction.commitUnit(new ConstructionActivities.CommitInput(in.job(), unitId(), files, message));
        commitSha = c.sha();
        audit(c.changed() ? "COMMITTED" : "COMMIT_UNCHANGED", unitId() + " → " + c.sha());
    }

    private static UnitStage stage(String stepId) {
        if (DESIGN_STEPS.contains(stepId)) {
            return UnitStage.DESIGNING;
        }
        if (LOCK.equals(stepId)) {
            return UnitStage.LOCKING;
        }
        return UnitStage.IMPLEMENTING;
    }

    /** Báo tiến độ cho workflow job (signal). Job đã đóng → bỏ qua. */
    private void report(UnitStage stage) {
        Optional<String> parent = Workflow.getInfo().getParentWorkflowId();
        if (parent.isEmpty()) {
            return;
        }
        String current = running.isEmpty() ? null : String.join(",", running);
        try {
            Workflow.newExternalWorkflowStub(AidlcJobWorkflow.class, parent.get())
                    .unitProgress(new UnitStatus(unitId(), stage, current, lockVersion, in.unit().dependsOn()));
        } catch (SignalExternalWorkflowException e) {
            log.warn("cannot report progress of unit {}: {}", unitId(), e.getMessage());
        }
    }

    private void audit(String action, String detail) {
        audit.add(new ProgressInput.AuditEntry(Instant.ofEpochMilli(Workflow.currentTimeMillis()), "orchestrator", action, detail));
    }
}
