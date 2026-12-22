package com.aidlc.contracts.stagegraph;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

class StageGraphsTest {

    private static StageStep agent(String id, List<String> after, List<String> inputs, List<String> outputs) {
        return new StageStep(id, "s" + id.replace('.', '-'), "Step " + id, StepKind.AGENT, StepScope.JOB, "product",
                null, inputs, outputs, after, null, false, "steps/" + id + "/SKILL.md");
    }

    private static StageStep unitStep(String id, StepKind kind, List<String> after) {
        return new StageStep(id, "u" + id, "Unit step " + id, kind, StepScope.PER_UNIT,
                kind == StepKind.CODE ? StageStep.ORCHESTRATOR : "architect",
                null, null, List.of(id + ".md"), after, null, false,
                kind == StepKind.CODE ? null : "steps/" + id + "/SKILL.md");
    }

    private static StageGraph graph(List<StageStep> rg, List<StageStep> perUnit) {
        return new StageGraph(1, Map.of(), rg, new ConstructionGraph(perUnit, List.of()));
    }

    @Test
    void ordersStepsByAfterKeepingDeclarationOrderForPeers() {
        // Construction per-unit: 3.1 ‖ (3.2 → 3.3), rồi LOCK, rồi 3.5a ‖ 3.5b
        var steps = List.of(
                unitStep("3.1", StepKind.AGENT, List.of()),
                unitStep("3.2", StepKind.AGENT, List.of()),
                unitStep("3.3", StepKind.AGENT, List.of("3.2")),
                unitStep("LOCK", StepKind.CODE, List.of("3.1", "3.3")),
                unitStep("3.5a", StepKind.AGENT, List.of("LOCK")),
                unitStep("3.5b", StepKind.AGENT, List.of("LOCK")));

        assertThat(StageGraphs.topologicalOrder(steps)).extracting(StageStep::id)
                .containsExactly("3.1", "3.2", "3.3", "LOCK", "3.5a", "3.5b");
        assertThat(StageGraphs.validate(graph(List.of(), steps))).isEmpty();
    }

    @Test
    void ordersStepsDeclaredOutOfOrder() {
        var steps = List.of(
                agent("2", List.of("1"), null, List.of("b.md")),
                agent("1", List.of(), null, List.of("a.md")));
        assertThat(StageGraphs.topologicalOrder(steps)).extracting(StageStep::id).containsExactly("1", "2");
    }

    @Test
    void detectsCycles() {
        var steps = List.of(
                agent("1", List.of("2"), null, List.of("a.md")),
                agent("2", List.of("1"), null, List.of("b.md")));
        assertThatThrownBy(() -> StageGraphs.topologicalOrder(steps)).hasMessageContaining("cycle");
        assertThat(StageGraphs.validate(graph(steps, List.of()))).anyMatch(e -> e.contains("cycle"));
    }

    @Test
    void reportsStructuralErrors() {
        var noSkill = new StageStep("1.1", "x", "X", StepKind.AGENT, StepScope.JOB, "product",
                null, null, List.of(), null, null, false, null);
        var codeWithLead = new StageStep("0.1", "y", "Y", StepKind.CODE, StepScope.PER_UNIT, "product",
                null, null, null, List.of("missing"), null, false, null);
        var dup = agent("1.1", List.of(), null, List.of("a.md"));

        List<String> errors = StageGraphs.validate(graph(List.of(noSkill, codeWithLead, dup), List.of()));

        assertThat(errors).contains(
                "duplicate step id: 1.1",
                "agent step 1.1 has no skill",
                "agent step 1.1 has no outputs",
                "code step 0.1 must be led by the orchestrator",
                "requirementGathering: step 0.1 must have scope JOB",
                "requirementGathering: step 0.1 depends on unknown step missing");
    }

    @Test
    void downstreamFollowsFileDependenciesAndAliases() {
        var g = new StageGraph(1,
                Map.of("inception/user-stories.md", "inception/stories.md"),
                List.of(
                        agent("2.3", List.of(), List.of("ideation/intent.md"), List.of("inception/requirements.md")),
                        agent("2.4", List.of("2.3"), List.of("inception/requirements.md"), List.of("inception/stories.md")),
                        agent("2.5", List.of("2.4"), List.of("inception/user-stories.md"), List.of("inception/mockups.md")),
                        agent("2.6", List.of("2.5"), List.of("ideation/intent.md"), List.of("inception/components.md"))),
                new ConstructionGraph(List.of(), List.of()));

        assertThat(StageGraphs.downstreamOf(g, g.requirementGathering(), Set.of("2.3")))
                .as("2.4 đọc requirements; 2.5 đọc user-stories (alias của stories.md); 2.6 không phụ thuộc")
                .containsExactly("2.3", "2.4", "2.5");
        assertThat(StageGraphs.downstreamOf(g, g.requirementGathering(), Set.of("2.6"))).containsExactly("2.6");
    }

    @Test
    void graphLooksUpStepsAndAliases() {
        var g = new StageGraph(1, Map.of("a", "b"), List.of(agent("1.1", null, null, List.of("x.md"))),
                new ConstructionGraph(List.of(unitStep("3.1", StepKind.AGENT, null)), List.of()));
        assertThat(g.step("3.1")).isPresent();
        assertThat(g.step("9.9")).isEmpty();
        assertThat(g.resolveInput("a")).isEqualTo("b");
        assertThat(g.resolveInput("c")).isEqualTo("c");
        assertThat(g.allSteps()).extracting(StageStep::id).containsExactly("1.1", "3.1");
    }
}
