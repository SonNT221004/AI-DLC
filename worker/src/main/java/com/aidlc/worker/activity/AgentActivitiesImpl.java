package com.aidlc.worker.activity;

import com.aidlc.agent.AgentException;
import com.aidlc.agent.AgentRequest;
import com.aidlc.agent.AgentResult;
import com.aidlc.agent.AgentRunner;
import com.aidlc.agent.AgentWorkspace;
import com.aidlc.agent.StubAgentRunner;
import com.aidlc.contracts.workflow.ArtifactRef;
import com.aidlc.worker.files.JobFiles;
import com.aidlc.worker.stagegraph.Facts;
import com.aidlc.worker.stagegraph.UnitPlan;
import com.aidlc.worker.stagegraph.UnitSpec;
import io.temporal.failure.ApplicationFailure;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import org.springframework.stereotype.Component;

/**
 * {@code runAgentStep}: gọi {@link AgentRunner} với workspace của job, kiểm tra agent ghi đủ và chỉ ghi
 * output khai báo, rồi lưu phiên bản mới vào object store.
 */
@Component
public class AgentActivitiesImpl implements AgentActivities {

    private final AgentRunner runner;
    private final JobFiles files;

    public AgentActivitiesImpl(AgentRunner runner, JobFiles files) {
        this.runner = runner;
        this.files = files;
    }

    @Override
    public StepOutcome runAgentStep(StepRunInput in) {
        var job = in.job();
        var step = in.step();
        List<String> outputs = step.outputsFor(in.unitId());
        BufferedWorkspace ws = new BufferedWorkspace(in.workspace(), files);
        AgentRequest request = new AgentRequest(job.jobId(), job.orgId(), job.projectId(), step, in.unitId(),
                job.intent(), job.profile(), in.techStack(), in.facts(), in.feedback(), in.revision(), outputs);
        AgentResult result;
        try {
            result = runner.run(request, ws);
        } catch (AgentException e) {
            throw e.retryable()
                    ? ApplicationFailure.newFailureWithCause(e.getMessage(), Failures.AGENT_FAILED, e)
                    : ApplicationFailure.newNonRetryableFailureWithCause(e.getMessage(), Failures.AGENT_FAILED, e);
        }

        Set<String> extra = new TreeSet<>(ws.written.keySet());
        extra.removeAll(outputs);
        if (!extra.isEmpty()) {
            throw ApplicationFailure.newFailure("step " + step.id() + " wrote undeclared files " + extra,
                    Failures.AGENT_OUTPUT_INVALID);
        }
        List<String> missing = outputs.stream().filter(o -> !ws.written.containsKey(o)).toList();
        if (!missing.isEmpty()) {
            throw ApplicationFailure.newFailure("step " + step.id() + " did not write " + missing,
                    Failures.AGENT_OUTPUT_INVALID);
        }

        Map<String, Object> facts = new LinkedHashMap<>();
        List<UnitSpec> units = List.of();
        for (String path : outputs) {
            if (path.endsWith("/" + StubAgentRunner.UNIT_DEPENDENCY_FILE)) {
                try {
                    UnitPlan plan = UnitPlan.parse(ws.written.get(path));
                    units = plan.units();
                    facts.put(Facts.UNITS_COUNT, units.size());
                } catch (IllegalArgumentException e) {
                    throw ApplicationFailure.newFailure("step " + step.id() + ": " + path + ": " + e.getMessage(),
                            Failures.AGENT_OUTPUT_INVALID);
                }
            }
        }

        List<ArtifactRef> refs = new ArrayList<>();
        for (String path : outputs) {
            refs.add(files.write(job.jobId(), step.id(), in.unitId(), path, ws.written.get(path), in.workspace().get(path)));
        }
        return new StepOutcome(refs, facts, null, units, result.summary());
    }

    /** Đọc từ phiên bản hiện tại trong object store; ghi vào bộ đệm, chỉ lưu sau khi kiểm tra xong. */
    static final class BufferedWorkspace implements AgentWorkspace {
        private final Map<String, ArtifactRef> current;
        private final JobFiles files;
        final Map<String, String> written = new LinkedHashMap<>();

        BufferedWorkspace(Map<String, ArtifactRef> current, JobFiles files) {
            this.current = current;
            this.files = files;
        }

        @Override
        public Optional<String> read(String path) {
            if (written.containsKey(path)) {
                return Optional.of(written.get(path));
            }
            ArtifactRef ref = current.get(path);
            return ref == null ? Optional.empty() : files.read(ref);
        }

        @Override
        public List<String> paths() {
            Set<String> all = new TreeSet<>(current.keySet());
            all.addAll(written.keySet());
            return List.copyOf(all);
        }

        @Override
        public void write(String path, String content) {
            if (content == null) {
                throw new IllegalArgumentException("content must not be null: " + path);
            }
            written.put(path, content);
        }
    }
}
