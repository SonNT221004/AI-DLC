package com.aidlc.worker.activity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.aidlc.agent.AgentResult;
import com.aidlc.agent.AgentRunner;
import com.aidlc.agent.StubAgentRunner;
import com.aidlc.contracts.stagegraph.StageStep;
import com.aidlc.contracts.stagegraph.StepKind;
import com.aidlc.contracts.stagegraph.StepScope;
import com.aidlc.contracts.workflow.JobInput;
import com.aidlc.shared.storage.InMemoryObjectStore;
import com.aidlc.worker.files.JobFiles;
import com.aidlc.worker.stagegraph.Facts;
import io.temporal.failure.ApplicationFailure;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class AgentActivitiesImplTest {

    final JobFiles files = new JobFiles(new InMemoryObjectStore());
    final JobInput job = new JobInput("job-1", "p", "o", 1, "u", "intent", null, null, null, "S", "P", null);
    final StageStep step = new StageStep("2.7", "units-generation", "Units", StepKind.AGENT, StepScope.JOB, "architect",
            null, List.of("a/in.md"), List.of("a/unit-of-work.md", "a/unit-of-work-dependency.json"), null, null, true, "s");

    StepRunInput input(Map<String, com.aidlc.contracts.workflow.ArtifactRef> ws) {
        return new StepRunInput(job, step, null, ws, Map.of(), Map.of(), List.of(), 0, Map.of());
    }

    @Test
    void storesOutputsReadsUnitsAndKeepsVersionWhenUnchanged() {
        var activity = new AgentActivitiesImpl(new StubAgentRunner(3), files);
        StepOutcome first = activity.runAgentStep(input(Map.of()));
        assertThat(first.outputs()).extracting(r -> r.version()).containsExactly(1, 1);
        assertThat(first.facts()).containsEntry(Facts.UNITS_COUNT, 3);
        assertThat(first.units()).hasSize(3);

        var ws = Map.of(first.outputs().get(0).path(), first.outputs().get(0), first.outputs().get(1).path(), first.outputs().get(1));
        StepOutcome again = activity.runAgentStep(input(ws));
        assertThat(again.outputs()).isEqualTo(first.outputs());
    }

    @Test
    void rejectsUndeclaredAndMissingOutputs() {
        AgentRunner extra = (r, ws) -> {
            r.outputs().forEach(o -> ws.write(o, "{\"units\":[{\"id\":\"u1\"}]}"));
            ws.write("backend/app.ts", "x");
            return new AgentResult("x");
        };
        assertThatThrownBy(() -> new AgentActivitiesImpl(extra, files).runAgentStep(input(Map.of())))
                .isInstanceOf(ApplicationFailure.class).hasMessageContaining("undeclared").hasMessageContaining("backend/app.ts");

        AgentRunner partial = (r, ws) -> {
            ws.write("a/unit-of-work.md", "x");
            return new AgentResult("x");
        };
        assertThatThrownBy(() -> new AgentActivitiesImpl(partial, files).runAgentStep(input(Map.of())))
                .isInstanceOf(ApplicationFailure.class).hasMessageContaining("did not write");
    }
}
