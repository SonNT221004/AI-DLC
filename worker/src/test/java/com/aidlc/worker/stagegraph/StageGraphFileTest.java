package com.aidlc.worker.stagegraph;

import static org.assertj.core.api.Assertions.assertThat;

import com.aidlc.contracts.stagegraph.StageGraph;
import com.aidlc.contracts.stagegraph.StageGraphs;
import com.aidlc.contracts.stagegraph.StageStep;
import com.aidlc.contracts.stagegraph.StepKind;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** {@code skills/stage-graph.json} của repo (đóng gói vào classpath) khớp bảng 12 bước + giai đoạn 0. */
class StageGraphFileTest {

    final StageGraph graph = StageGraphLoader.load(null);

    @Test
    void requirementGatheringHasStageZeroAndTwelveAgentSteps() {
        List<StageStep> order = StageGraphs.topologicalOrder(graph.requirementGathering());
        assertThat(order).extracting(StageStep::id).containsExactly(
                "0.1", "0.2", "0.3", "1.1", "1.2", "1.3", "1.4", "2.1", "2.2", "2.3", "2.4", "2.5", "2.6", "2.7", "2.8", "2.8c");
        assertThat(order.stream().filter(s -> s.kind() == StepKind.CODE).map(StageStep::id)).containsExactly("0.1", "0.2", "0.3", "2.8c");
        assertThat(order.stream().filter(StageStep::isAgent)).hasSize(12);
    }

    @Test
    void conditionsUseOnlyKnownVariables() {
        for (StageStep s : graph.allSteps()) {
            if (s.condition() == null) {
                continue;
            }
            for (String v : ConditionEvaluator.variables(s.condition())) {
                assertThat(Facts.KNOWN.contains(v) || v.startsWith(Facts.FLAG_PREFIX))
                        .as("step %s uses unknown variable %s", s.id(), v).isTrue();
            }
        }
        assertThat(graph.requirementGathering().stream().filter(s -> s.condition() != null).map(StageStep::id))
                .containsExactlyInAnyOrder("1.3", "2.1", "2.2", "2.4", "2.5", "2.6", "2.8", "2.8c");
    }

    @Test
    void reviewersOnDifferentModelAt23And27() {
        assertThat(graph.requirementGathering().stream().filter(StageStep::reviewerModelMustDiffer).map(StageStep::id))
                .containsExactly("2.3", "2.7");
    }

    /** 2.8c chạy đúng khi 2.8 không chạy: điều kiện là phủ định của nhau, cùng ghi phase-check. */
    @Test
    void phaseCheckStepRunsExactlyWhen28IsSkipped() {
        StageStep contract = graph.step("2.8").orElseThrow();
        StageStep check = graph.step("2.8c").orElseThrow();
        assertThat(check.outputs()).containsExactly("aidlc-docs/inception/phase-check-inception.md");
        assertThat(contract.outputs()).containsAll(check.outputs());
        for (int units : new int[] {1, 2}) {
            for (boolean api : new boolean[] {true, false}) {
                var facts = java.util.Map.<String, Object>of(Facts.UNITS_COUNT, units, Facts.PROJECT_HAS_PUBLIC_API, api);
                assertThat(ConditionEvaluator.test(check.condition(), facts))
                        .isNotEqualTo(ConditionEvaluator.test(contract.condition(), facts));
            }
        }
    }

    @Test
    void constructionMatchesBddFlow() {
        assertThat(StageGraphs.topologicalOrder(graph.construction().perUnit())).extracting(StageStep::id)
                .containsExactly("3.1", "3.2", "3.3", "LOCK", "3.5a", "3.5b", "COMMIT");
        assertThat(StageGraphs.topologicalOrder(graph.construction().once())).extracting(StageStep::id)
                .containsExactly("3.6", "GATE", "FIX", "PR", "SIGNOFF");
        assertThat(graph.construction().perUnit().stream().filter(StageStep::isAgent).map(StageStep::id))
                .containsExactly("3.1", "3.2", "3.3", "3.5a", "3.5b");
        assertThat(graph.step("LOCK").orElseThrow().after()).containsExactlyInAnyOrder("3.1", "3.3");
        assertThat(graph.step("COMMIT").orElseThrow().after()).containsExactlyInAnyOrder("3.5a", "3.5b");
        // FIX về 3.1 kéo theo LOCK mới và 3.5a/3.5b; về 3.5a chỉ 3.5a rồi commit.
        var perUnit = StageGraphs.topologicalOrder(graph.construction().perUnit());
        assertThat(StepSets.withDescendants(perUnit, Set.of("3.1"))).containsExactly("3.1", "LOCK", "3.5a", "3.5b", "COMMIT");
        assertThat(StepSets.withDescendants(perUnit, Set.of("3.5a"))).containsExactly("3.5a", "COMMIT");
        // 3.1 luôn chạy (LOCK cần .feature); 3.2/3.3 tắt được bằng cờ.
        assertThat(graph.step("3.1").orElseThrow().condition()).isNull();
        assertThat(graph.step("3.1").orElseThrow().outputsFor("u1"))
                .contains("tests/bdd/features/u1.feature", "aidlc-docs/construction/u1/functional-design/baseline-check.json");
    }

    /** Tên file đầu vào theo tài liệu BDD trỏ tới output thật của Requirement Gathering. */
    @Test
    void inputAliasesPointToRequirementGatheringOutputs() {
        Set<String> rgOutputs = new java.util.HashSet<>();
        graph.requirementGathering().forEach(s -> rgOutputs.addAll(s.outputs()));
        assertThat(graph.inputAliases()).isNotEmpty();
        graph.inputAliases().values().forEach(target -> assertThat(rgOutputs).contains(target));
    }

    @Test
    void outputsAreUniqueAndUnderAidlcDocs() {
        Set<String> seen = new java.util.HashSet<>();
        for (StageStep s : graph.requirementGathering()) {
            if (s.id().equals("2.8c")) {
                continue;
            }
            for (String o : s.outputs()) {
                assertThat(o).startsWith("aidlc-docs/");
                assertThat(seen.add(o)).as("output %s produced twice", o).isTrue();
            }
        }
    }

    /** Sửa 2.3 kéo theo các bước dùng requirements.md. */
    @Test
    void downstreamOfRequirements() {
        var steps = StageGraphs.topologicalOrder(graph.requirementGathering());
        assertThat(StageGraphs.downstreamOf(graph, steps, Set.of("2.3")))
                .containsExactly("2.3", "2.4", "2.5", "2.6", "2.7", "2.8", "2.8c");
        assertThat(StageGraphs.downstreamOf(graph, steps, Set.of("2.8"))).containsExactly("2.8");
    }
}
