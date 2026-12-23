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
                "0.1", "0.2", "0.3", "1.1", "1.2", "1.3", "1.4", "2.1", "2.2", "2.3", "2.4", "2.5", "2.6", "2.7", "2.8");
        assertThat(order.stream().filter(s -> s.kind() == StepKind.CODE).map(StageStep::id)).containsExactly("0.1", "0.2", "0.3");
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
                .containsExactlyInAnyOrder("1.3", "2.1", "2.2", "2.4", "2.5", "2.6", "2.8");
    }

    @Test
    void reviewersOnDifferentModelAt23And27() {
        assertThat(graph.requirementGathering().stream().filter(StageStep::reviewerModelMustDiffer).map(StageStep::id))
                .containsExactly("2.3", "2.7");
    }

    @Test
    void outputsAreUniqueAndUnderAidlcDocs() {
        Set<String> seen = new java.util.HashSet<>();
        for (StageStep s : graph.requirementGathering()) {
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
                .containsExactly("2.3", "2.4", "2.5", "2.6", "2.7", "2.8");
        assertThat(StageGraphs.downstreamOf(graph, steps, Set.of("2.8"))).containsExactly("2.8");
    }
}
