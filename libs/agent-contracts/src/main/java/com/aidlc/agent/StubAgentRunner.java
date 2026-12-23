package com.aidlc.agent;

import com.aidlc.contracts.stagegraph.Participant;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Agent giả: ghi placeholder cho mọi output của bước, không gọi LLM.
 *
 * <p>Nội dung tất định theo (bước, unit, ý định, góp ý, lượt): chạy lại cùng đầu vào cho cùng nội dung,
 * nên activity retry không sinh phiên bản tài liệu mới; có góp ý thì nội dung đổi → phiên bản mới.
 *
 * <p>File JSON có cấu trúc tối thiểu để workflow đọc được, ví dụ {@code unit-of-work-dependency.json}
 * chứa {@code unitCount} unit; unit 2..n phụ thuộc unit-1.
 *
 * <p>TODO(agent-runtime): thay class này bằng runner thật (xem {@link AgentRunner}).
 */
public class StubAgentRunner implements AgentRunner {

    public static final String UNIT_DEPENDENCY_FILE = "unit-of-work-dependency.json";

    private static final ObjectMapper JSON = new ObjectMapper().enable(SerializationFeature.INDENT_OUTPUT);

    private final int unitCount;

    public StubAgentRunner(int unitCount) {
        if (unitCount < 1) {
            throw new IllegalArgumentException("unitCount must be >= 1");
        }
        this.unitCount = unitCount;
    }

    public StubAgentRunner() {
        this(2);
    }

    @Override
    public AgentResult run(AgentRequest request, AgentWorkspace workspace) {
        List<String> inputs = request.step().inputs();
        Map<String, Boolean> seen = new LinkedHashMap<>();
        for (String in : inputs) {
            seen.put(in, workspace.read(in).isPresent());
        }
        for (String out : request.outputs()) {
            workspace.write(out, out.endsWith(".json") ? json(out, request) : markdown(out, request, seen));
        }
        return new AgentResult("stub wrote " + request.outputs().size() + " file(s) for step " + request.step().id()
                + (request.unitId() == null ? "" : " unit " + request.unitId()));
    }

    private String markdown(String path, AgentRequest r, Map<String, Boolean> inputs) {
        StringBuilder md = new StringBuilder();
        String file = path.substring(path.lastIndexOf('/') + 1);
        md.append("# ").append(file).append("\n\n");
        md.append("> Bản nháp do StubAgentRunner sinh cho bước ").append(r.step().id()).append(" ")
                .append(r.step().name()).append(". Chưa có agent thật.\n\n");
        md.append("- Job: `").append(r.jobId()).append("`\n");
        if (r.unitId() != null) {
            md.append("- Unit: `").append(r.unitId()).append("`\n");
        }
        md.append("- Lead: ").append(r.step().lead()).append("\n");
        if (!r.step().participants().isEmpty()) {
            md.append("- Tham gia: ").append(r.step().participants().stream()
                    .map(StubAgentRunner::participant).collect(Collectors.joining(", "))).append("\n");
        }
        md.append("- Lượt: ").append(r.revision()).append("\n\n");
        md.append("## Ý định\n\n").append(r.intent() == null ? "(không có)" : r.intent()).append("\n\n");
        if (!inputs.isEmpty()) {
            md.append("## Đầu vào\n\n");
            inputs.forEach((p, present) -> md.append("- `").append(p).append("`")
                    .append(present ? "" : " (chưa có, bỏ qua)").append("\n"));
            md.append("\n");
        }
        if (!r.feedback().isEmpty()) {
            md.append("## Góp ý đã xử lý\n\n");
            r.feedback().forEach(f -> md.append("- ").append(f.replace("\n", " ")).append("\n"));
            md.append("\n");
        }
        return md.toString();
    }

    private static String participant(Participant p) {
        return p.role() + " (" + p.interaction().name().toLowerCase() + ")";
    }

    private String json(String path, AgentRequest r) {
        Map<String, Object> doc = new LinkedHashMap<>();
        doc.put("generatedBy", "StubAgentRunner");
        doc.put("step", r.step().id());
        doc.put("revision", r.revision());
        if (path.endsWith(UNIT_DEPENDENCY_FILE)) {
            List<Map<String, Object>> units = new ArrayList<>();
            for (int i = 1; i <= unitCount; i++) {
                Map<String, Object> u = new LinkedHashMap<>();
                u.put("id", "unit-" + i);
                u.put("name", "Unit " + i);
                u.put("dependsOn", i == 1 ? List.of() : List.of("unit-1"));
                u.put("stories", List.of("US-" + i));
                units.add(u);
            }
            doc.put("units", units);
        } else if (path.endsWith("traceability.json")) {
            List<Map<String, Object>> reqs = new ArrayList<>();
            for (int i = 1; i <= unitCount; i++) {
                reqs.add(Map.of("id", "FR-" + i, "stories", List.of("US-" + i)));
            }
            doc.put("requirements", reqs);
        }
        try {
            return JSON.writeValueAsString(doc) + "\n";
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }
}
