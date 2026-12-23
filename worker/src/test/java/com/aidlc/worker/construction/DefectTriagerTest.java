package com.aidlc.worker.construction;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.aidlc.contracts.report.Defect;
import com.aidlc.contracts.report.DefectCategory;
import com.aidlc.contracts.report.FixRoute;
import com.aidlc.contracts.report.Severity;
import com.aidlc.worker.stagegraph.OutputPatterns;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

class DefectTriagerTest {

    static Defect d(String key, DefectCategory c, String unit) {
        return new Defect(key, c, Severity.HIGH, unit, key, null);
    }

    @Test
    void routesByCategoryAndUnit() {
        var r = DefectTriager.triage(1, "sha", List.of(
                d("u1:code", DefectCategory.CODE, "u1"),
                d("u2:step", DefectCategory.TEST_STEP, "u2"),
                d("u2:contract", DefectCategory.CONTRACT, "u2"),
                d("u2:step", DefectCategory.TEST_STEP, "u2")), Map.of(), 3);
        assertThat(r.triage().entries()).hasSize(3);
        assertThat(r.triage().blocked()).isFalse();
        var routes = DefectTriager.routesByUnit(r.triage().entries(), List.of("u1", "u2", "u3"));
        assertThat(routes).containsOnlyKeys("u1", "u2");
        assertThat(routes.get("u1")).containsExactly(FixRoute.CODE);
        assertThat(routes.get("u2")).containsExactlyInAnyOrder(FixRoute.TESTS, FixRoute.DESIGN);
        assertThat(DefectTriager.entrySteps(routes.get("u2"))).containsExactly("3.1", "3.5b");
    }

    @Test
    void integrationDefectAppliesToEveryUnitAndRunnerGoesToDevAndQa() {
        var r = DefectTriager.triage(1, "sha", List.of(d("db:migration", DefectCategory.DATABASE, null)), Map.of(), 3);
        var routes = DefectTriager.routesByUnit(r.triage().entries(), List.of("u1", "u2"));
        assertThat(routes).containsOnlyKeys("u1", "u2");
        assertThat(DefectTriager.entrySteps(routes.get("u1"))).containsExactly("3.5a", "3.5b");
    }

    @Test
    void sameDefectBeyondMaxAttemptsBlocks() {
        Map<String, Integer> attempts = Map.of();
        for (int round = 1; round <= 3; round++) {
            var r = DefectTriager.triage(round, "sha" + round, List.of(d("u1:code", DefectCategory.CODE, "u1")), attempts, 3);
            assertThat(r.triage().blocked()).isFalse();
            assertThat(r.triage().entries().get(0).attempt()).isEqualTo(round);
            attempts = r.attempts();
        }
        var fourth = DefectTriager.triage(4, "sha4", List.of(d("u1:code", DefectCategory.CODE, "u1"),
                d("u2:new", DefectCategory.CODE, "u2")), attempts, 3);
        assertThat(fourth.triage().blocked()).isTrue();
        assertThat(fourth.triage().blockedDefects()).containsExactly("u1:code");
    }

    @Test
    void scopeGuardKeepsQaOutOfProductionCode() {
        ScopeGuard.assertNoWritesOutsideScope("3.5b", List.of("tests/integration-regression/u1/a.ts"));
        ScopeGuard.assertNoWritesOutsideScope("3.5a", List.of("backend/u1/src/index.ts"));
        assertThatThrownBy(() -> ScopeGuard.assertNoWritesOutsideScope("3.5b",
                List.of("tests/x.ts", "backend/u1/src/index.ts", "frontend/App.tsx")))
                .isInstanceOf(ScopeGuard.ScopeViolation.class)
                .hasMessageContaining("backend/u1/src/index.ts").hasMessageContaining("frontend/App.tsx");
    }

    @Test
    void outputPatterns() {
        assertThat(OutputPatterns.matches("backend/**", "backend/u1/src/index.ts")).isTrue();
        assertThat(OutputPatterns.matches("backend/**", "frontend/x")).isFalse();
        assertThat(OutputPatterns.matches("tests/*.ts", "tests/a.ts")).isTrue();
        assertThat(OutputPatterns.matches("tests/*.ts", "tests/a/b.ts")).isFalse();
        assertThat(OutputPatterns.matches("a.md", "a.md")).isTrue();
        assertThat(OutputPatterns.matchesAny(List.of("x.md", "tests/bdd/step_bindings/u1/**"),
                "tests/bdd/step_bindings/u1/steps.ts")).isTrue();
        assertThat(Set.of(OutputPatterns.isPattern("a/**"), OutputPatterns.isPattern("a.md"))).containsExactlyInAnyOrder(true, false);
    }
}
