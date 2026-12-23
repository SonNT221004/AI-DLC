package com.aidlc.worker.activity;

import com.aidlc.agent.AgentException;
import com.aidlc.agent.AgentRequest;
import com.aidlc.agent.AgentResult;
import com.aidlc.agent.AgentRunner;
import com.aidlc.agent.AgentWorkspace;
import com.aidlc.agent.StubAgentRunner;
import com.aidlc.contracts.stagegraph.StageStep;
import com.aidlc.contracts.workflow.ArtifactRef;
import com.aidlc.worker.construction.ScopeGuard;
import com.aidlc.worker.files.JobFiles;
import com.aidlc.worker.stagegraph.Facts;
import com.aidlc.worker.stagegraph.OutputPatterns;
import com.aidlc.worker.stagegraph.UnitPlan;
import com.aidlc.worker.stagegraph.UnitSpec;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.temporal.failure.ApplicationFailure;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import org.springframework.stereotype.Component;

/**
 * {@code runAgentStep}: gọi {@link AgentRunner} với workspace của job, kiểm tra agent ghi đủ output bắt buộc,
 * chỉ ghi output khai báo (kể cả output dạng mẫu như {@code backend/**}) và không ghi vào vùng cấm của bước,
 * rồi lưu phiên bản mới vào object store.
 */
@Component
public class AgentActivitiesImpl implements AgentActivities {

    /** 3.2: tech stack code sản phẩm đã chốt (bảng phẳng, ví dụ {@code be.language}). */
    public static final String TECH_STACK_FILE = "tech-stack.json";

    private static final ObjectMapper JSON = new ObjectMapper();

    private final AgentRunner runner;
    private final JobFiles files;

    public AgentActivitiesImpl(AgentRunner runner, JobFiles files) {
        this.runner = runner;
        this.files = files;
    }

    @Override
    public StepOutcome runAgentStep(StepRunInput in) {
        var job = in.job();
        StageStep step = in.step();
        List<String> outputs = step.outputsFor(in.unitId());
        List<String> required = outputs.stream().filter(o -> !OutputPatterns.isPattern(o)).toList();
        BufferedWorkspace ws = new BufferedWorkspace(in.workspace(), files, in.inputAliases(), in.unitId());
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

        try {
            ScopeGuard.assertNoWritesOutsideScope(step.id(), ws.written.keySet());
        } catch (ScopeGuard.ScopeViolation e) {
            throw ApplicationFailure.newFailure(e.getMessage(), Failures.AGENT_OUTPUT_INVALID);
        }
        Set<String> extra = new TreeSet<>();
        for (String path : ws.written.keySet()) {
            if (!OutputPatterns.matchesAny(outputs, path)) {
                extra.add(path);
            }
        }
        if (!extra.isEmpty()) {
            throw ApplicationFailure.newFailure("step " + step.id() + " wrote undeclared files " + extra,
                    Failures.AGENT_OUTPUT_INVALID);
        }
        List<String> missing = required.stream().filter(o -> !ws.written.containsKey(o)).toList();
        if (!missing.isEmpty()) {
            throw ApplicationFailure.newFailure("step " + step.id() + " did not write " + missing,
                    Failures.AGENT_OUTPUT_INVALID);
        }

        Map<String, Object> facts = new LinkedHashMap<>();
        List<UnitSpec> units = List.of();
        Map<String, String> techStack = Map.of();
        for (String path : required) {
            if (path.endsWith("/" + StubAgentRunner.UNIT_DEPENDENCY_FILE)) {
                try {
                    UnitPlan plan = UnitPlan.parse(ws.written.get(path));
                    units = plan.units();
                    facts.put(Facts.UNITS_COUNT, units.size());
                } catch (IllegalArgumentException e) {
                    throw invalid(step, path, e.getMessage());
                }
            } else if (path.endsWith("/" + TECH_STACK_FILE)) {
                techStack = parseTechStack(step, path, ws.written.get(path));
            }
        }

        // Thứ tự lưu: output bắt buộc theo khai báo, rồi file khớp mẫu theo tên (tất định).
        List<String> toStore = new ArrayList<>(required);
        new TreeSet<>(ws.written.keySet()).stream().filter(p -> !required.contains(p)).forEach(toStore::add);
        List<ArtifactRef> refs = new ArrayList<>();
        for (String path : toStore) {
            refs.add(files.write(job.jobId(), step.id(), in.unitId(), path, ws.written.get(path), in.workspace().get(path)));
        }
        return new StepOutcome(refs, facts, techStack, units, result.summary());
    }

    private static Map<String, String> parseTechStack(StageStep step, String path, String json) {
        Map<String, String> stack;
        try {
            stack = JSON.readValue(json, new TypeReference<LinkedHashMap<String, String>>() {
            });
        } catch (IOException e) {
            throw invalid(step, path, "not a flat JSON object of strings: " + e.getMessage());
        }
        if (stack == null || stack.get("be.language") == null || stack.get("be.language").isBlank()) {
            throw invalid(step, path, "be.language is required");
        }
        return stack;
    }

    private static ApplicationFailure invalid(StageStep step, String path, String message) {
        return ApplicationFailure.newFailure("step " + step.id() + ": " + path + ": " + message,
                Failures.AGENT_OUTPUT_INVALID);
    }

    /**
     * Đọc từ phiên bản hiện tại trong object store; ghi vào bộ đệm, chỉ lưu sau khi kiểm tra xong.
     * Tên file đầu vào trong tài liệu được đổi sang file thực tế theo alias; {@code <unit-id>} thay bằng unit.
     */
    static final class BufferedWorkspace implements AgentWorkspace {
        private final Map<String, ArtifactRef> current;
        private final JobFiles files;
        private final Map<String, String> aliases;
        private final String unitId;
        final Map<String, String> written = new LinkedHashMap<>();

        BufferedWorkspace(Map<String, ArtifactRef> current, JobFiles files, Map<String, String> aliases, String unitId) {
            this.current = current;
            this.files = files;
            this.aliases = aliases;
            this.unitId = unitId;
        }

        String resolve(String path) {
            String p = aliases.getOrDefault(path, path);
            return unitId == null ? p : p.replace(StageStep.UNIT_PLACEHOLDER, unitId);
        }

        @Override
        public Optional<String> read(String path) {
            String p = resolve(path);
            if (written.containsKey(p)) {
                return Optional.of(written.get(p));
            }
            ArtifactRef ref = current.get(p);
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
