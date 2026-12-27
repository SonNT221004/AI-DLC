package com.aidlc.worker.construction;

import static org.assertj.core.api.Assertions.assertThat;

import com.aidlc.agent.FailureInjection;
import com.aidlc.agent.StubAgentRunner;
import com.aidlc.contracts.report.DefectCategory;
import com.aidlc.contracts.report.GateResult;
import com.aidlc.contracts.stagegraph.StageGraph;
import com.aidlc.contracts.workflow.ArtifactRef;
import com.aidlc.contracts.workflow.JobInput;
import com.aidlc.shared.storage.InMemoryObjectStore;
import com.aidlc.worker.activity.AgentActivitiesImpl;
import com.aidlc.worker.activity.StepOutcome;
import com.aidlc.worker.activity.StepRunInput;
import com.aidlc.worker.config.WorkerProperties;
import com.aidlc.worker.files.JobFiles;
import com.aidlc.worker.stagegraph.Facts;
import com.aidlc.worker.stagegraph.StageGraphLoader;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Output của {@link StubAgentRunner} cho Construction qua được LOCK và Cổng G (và trượt đúng khi có failure plan). */
class StubConstructionOutputsTest {

    final StageGraph graph = StageGraphLoader.load(null);
    final JobFiles files = new JobFiles(new InMemoryObjectStore());
    final JobInput job = new JobInput("job-1", "p", "o", 1, "u", "Shop sách", null, null, null, "S", "P", null);
    final ConstructionActivitiesImpl construction = new ConstructionActivitiesImpl(
            new WorkerProperties(false, null, Path.of("build/tmp"), 1, null, null, null), files, null);

    Map<String, ArtifactRef> run(AgentActivitiesImpl agents, Map<String, ArtifactRef> ws, String stepId, String unit,
            Map<String, Object> facts, int revision) {
        StepOutcome out = agents.runAgentStep(new StepRunInput(job, graph.step(stepId).orElseThrow(), unit, ws, facts,
                job.profile().defaultTechStack(), List.of(), revision, graph.inputAliases()));
        Map<String, ArtifactRef> next = new LinkedHashMap<>(ws);
        out.outputs().forEach(r -> next.put(r.path(), r));
        return next;
    }

    @Test
    void stubDesignLocksAndReportsPassTheGate() {
        var plan = List.of(new FailureInjection("3.6", 1, DefectCategory.CODE, "unit-1", null, null));
        var agents = new AgentActivitiesImpl(new StubAgentRunner(2, plan), files);
        Map<String, ArtifactRef> ws = new LinkedHashMap<>();
        for (String step : List.of("3.1", "3.2", "3.3")) {
            ws = run(agents, ws, step, "unit-1", Map.of(), 0);
        }
        List<ArtifactRef> design = ws.values().stream().toList();
        var lock = construction.lockUnitVersion(new ConstructionActivities.LockInput(job, "unit-1", design, null, List.of(),
                "2026-01-01T00:00:00Z"));
        assertThat(lock.problems()).isEmpty();
        assertThat(lock.accepted()).isTrue();
        assertThat(lock.version()).isEqualTo(1);

        // Cùng nội dung → giữ bản khóa; đổi 3.1 → v2.
        var again = construction.lockUnitVersion(new ConstructionActivities.LockInput(job, "unit-1", design, lock.lock(),
                List.of(), "2026-01-02T00:00:00Z"));
        assertThat(again.version()).isEqualTo(1);
        assertThat(again.lock()).isEqualTo(lock.lock());
        Map<String, ArtifactRef> redesigned = run(agents, ws, "3.1", "unit-1", Map.of(), 1);
        var v2 = construction.lockUnitVersion(new ConstructionActivities.LockInput(job, "unit-1",
                List.copyOf(redesigned.values()), lock.lock(), List.of(), "2026-01-03T00:00:00Z"));
        assertThat(v2.version()).isEqualTo(2);

        ws.put(lock.lock().path(), lock.lock());
        Map<String, ArtifactRef> impl = run(agents, ws, "3.5a", "unit-1", Map.of(), 0);
        assertThat(impl.keySet()).contains("backend/unit-1/src/index.ts", "frontend/unit-1/src/App.tsx",
                "tests/unit/be/unit-1/index.test.ts");
        Map<String, ArtifactRef> tests = run(agents, ws, "3.5b", "unit-1", Map.of(), 0);
        assertThat(tests.keySet()).contains("tests/bdd/features/unit-1-authz.feature",
                "tests/integration-regression/unit-1/regression.test.ts")
                .noneMatch(p -> p.startsWith("backend/") || p.startsWith("frontend/"));

        Map<String, Object> facts = Map.of(Facts.COMMIT_SHA, "sha-1", Facts.UNITS_COUNT, 2);
        assertThat(gate(run(agents, ws, "3.6", null, facts, 0), "sha-1").passed()).isTrue();
        // Báo cáo cũ so với HEAD mới → không đạt.
        assertThat(gate(run(agents, ws, "3.6", null, facts, 0), "sha-2").passed()).isFalse();
        // Lượt 1 có lỗi cố ý.
        GateResult failed = gate(run(agents, ws, "3.6", null, Map.of(Facts.COMMIT_SHA, "sha-3"), 1), "sha-3");
        assertThat(failed.passed()).isFalse();
        assertThat(failed.defects()).extracting(d -> d.key()).containsExactly("unit-1:code:stub");
    }

    @Test
    void failurePlanParsesFromEnvironmentJson() {
        var plan = FailureInjection.parseList("[{\"step\":\"3.6\",\"revision\":0,\"category\":\"SECURITY\",\"unit\":\"unit-2\"}]");
        assertThat(plan).hasSize(1);
        assertThat(plan.get(0).toDefect().key()).isEqualTo("unit-2:security:stub");
        assertThat(plan.get(0).toDefect().severity().isSevere()).isTrue();
        assertThat(FailureInjection.parseList("")).isEmpty();
    }

    GateResult gate(Map<String, ArtifactRef> ws, String head) {
        String dir = ConstructionActivitiesImpl.BUILD_AND_TEST;
        List<ArtifactRef> thresholds = ws.values().stream().filter(r -> r.path().endsWith("qa-thresholds.json")).toList();
        return construction.evaluateQualityGate(new ConstructionActivities.GateInput(job, head,
                ws.get(dir + QualityGate.QA_REPORT), ws.get(dir + QualityGate.COVERAGE_REPORT),
                ws.get(dir + QualityGate.SECURITY_REPORT), thresholds));
    }
}
