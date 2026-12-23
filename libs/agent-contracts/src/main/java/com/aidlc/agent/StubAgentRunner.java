package com.aidlc.agent;

import com.aidlc.contracts.report.CoverageReport;
import com.aidlc.contracts.report.Defect;
import com.aidlc.contracts.report.DefectCategory;
import com.aidlc.contracts.report.QaReport;
import com.aidlc.contracts.report.QaThresholds;
import com.aidlc.contracts.report.SecurityReport;
import com.aidlc.contracts.stagegraph.Participant;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Agent giả: ghi placeholder cho mọi output của bước, không gọi LLM.
 *
 * <p>Nội dung tất định theo (bước, unit, ý định, góp ý, lượt): chạy lại cùng đầu vào cho cùng nội dung,
 * nên activity retry không sinh phiên bản mới; có góp ý hoặc lượt mới thì nội dung đổi → phiên bản mới.
 *
 * <p>File có cấu trúc đủ để orchestrator kiểm tra:
 * <ul>
 *   <li>2.7 {@code unit-of-work-dependency.json}: {@code unitCount} unit; unit 2..n phụ thuộc unit-1</li>
 *   <li>3.1: AC-1, AC-2 trong {@code domain-rules.md}, mỗi AC một scenario gắn tag trong {@code .feature},
 *       endpoint khớp {@code api-contract.yaml}, mock và {@code baseline-check.json} hợp lệ (LOCK đạt)</li>
 *   <li>3.2: {@code qa-thresholds.json}, {@code tech-stack.json}</li>
 *   <li>3.5a / 3.5b: file code / test cụ thể cho output dạng mẫu ({@code backend/**}), đuôi file theo tech stack</li>
 *   <li>3.6: báo cáo QA / coverage / security gắn {@code commit.sha}, đạt Cổng G, trừ lỗi cố ý theo
 *       {@link FailureInjection failure plan}</li>
 * </ul>
 *
 * <p>TODO(agent-runtime): thay class này bằng runner thật (xem {@link AgentRunner}).
 */
public class StubAgentRunner implements AgentRunner {

    public static final String UNIT_DEPENDENCY_FILE = "unit-of-work-dependency.json";
    static final String COMMIT_SHA_FACT = "commit.sha";
    static final String UNITS_COUNT_FACT = "units.count";

    private static final ObjectMapper JSON = new ObjectMapper().enable(SerializationFeature.INDENT_OUTPUT);

    private final int unitCount;
    private final List<FailureInjection> failurePlan;

    public StubAgentRunner(int unitCount, List<FailureInjection> failurePlan) {
        if (unitCount < 1) {
            throw new IllegalArgumentException("unitCount must be >= 1");
        }
        this.unitCount = unitCount;
        this.failurePlan = failurePlan == null ? List.of() : List.copyOf(failurePlan);
    }

    public StubAgentRunner(int unitCount) {
        this(unitCount, List.of());
    }

    public StubAgentRunner() {
        this(2);
    }

    public List<FailureInjection> failurePlan() {
        return failurePlan;
    }

    @Override
    public AgentResult run(AgentRequest request, AgentWorkspace workspace) {
        Map<String, Boolean> seen = new LinkedHashMap<>();
        for (String in : request.step().inputs()) {
            String path = request.unitId() == null ? in : in.replace("<unit-id>", request.unitId());
            seen.put(path, present(path, workspace));
        }
        int files = 0;
        for (String out : request.outputs()) {
            if (out.contains("*")) {
                String path = concreteFile(out, request);
                if (path != null) {
                    workspace.write(path, code(path, request));
                    files++;
                }
                continue;
            }
            workspace.write(out, content(out, request, seen));
            files++;
        }
        return new AgentResult("stub wrote " + files + " file(s) for step " + request.step().id()
                + (request.unitId() == null ? "" : " unit " + request.unitId()));
    }

    /** Input có {@code <unit-id>} (bước 3.6 đọc file của mọi unit): có ít nhất một file khớp. */
    private static boolean present(String input, AgentWorkspace ws) {
        if (!input.contains("<unit-id>")) {
            return ws.read(input).isPresent();
        }
        Pattern p = Pattern.compile(Pattern.quote(input).replace("<unit-id>", "\\E[^/]+\\Q"));
        return ws.paths().stream().anyMatch(path -> p.matcher(path).matches());
    }

    private String content(String path, AgentRequest r, Map<String, Boolean> inputs) {
        String file = path.substring(path.lastIndexOf('/') + 1);
        String unit = r.unitId() == null ? "job" : r.unitId();
        return switch (file) {
            case UNIT_DEPENDENCY_FILE -> json(unitPlan(r));
            case "traceability.json" -> json(traceability(r));
            case "api-contract.yaml" -> apiContract(unit, r);
            case "mock-fixtures.json" -> json(Map.of("revision", r.revision(), "fixtures", List.of(
                    Map.of("endpoint", "GET /" + unit + "/items", "status", 200, "body", List.of(Map.of("id", 1, "name", "Sample"))),
                    Map.of("endpoint", "POST /" + unit + "/items", "status", 201, "body", Map.of("id", 2, "name", "New")))));
            case "baseline-check.json" -> json(Map.of("revision", r.revision(), "runnerReady", true, "scenarios", List.of(
                    Map.of("id", "AC-1", "passedOnBaseline", false), Map.of("id", "AC-2", "passedOnBaseline", false))));
            case "qa-thresholds.json" -> json(thresholds(r));
            case "tech-stack.json" -> json(new LinkedHashMap<>(r.techStack()));
            case "bdd-qa-report.json" -> json(qaReport(r));
            case "coverage-report.json" -> json(new CoverageReport(commitSha(r), 86.5, 74.0));
            case "security-sast-sca-report.json" -> json(securityReport(r));
            case "domain-rules.md" -> domainRules(unit, r, inputs);
            default -> {
                if (file.endsWith(".feature")) {
                    yield file.endsWith("-authz.feature") ? authzFeature(unit, r) : feature(unit, r);
                }
                if (file.endsWith(".json")) {
                    yield json(Map.of("generatedBy", "StubAgentRunner", "step", r.step().id(), "revision", r.revision()));
                }
                yield markdown(path, r, inputs);
            }
        };
    }

    // ------------------------------------------------------------------ Requirement Gathering

    private Map<String, Object> unitPlan(AgentRequest r) {
        Map<String, Object> doc = header(r);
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
        return doc;
    }

    private Map<String, Object> traceability(AgentRequest r) {
        Map<String, Object> doc = header(r);
        List<Map<String, Object>> reqs = new ArrayList<>();
        for (int i = 1; i <= unitCount; i++) {
            reqs.add(Map.of("id", "FR-" + i, "stories", List.of("US-" + i)));
        }
        doc.put("requirements", reqs);
        return doc;
    }

    private static Map<String, Object> header(AgentRequest r) {
        Map<String, Object> doc = new LinkedHashMap<>();
        doc.put("generatedBy", "StubAgentRunner");
        doc.put("step", r.step().id());
        doc.put("revision", r.revision());
        return doc;
    }

    // ------------------------------------------------------------------ 3.1 / 3.2

    private static String apiContract(String unit, AgentRequest r) {
        return """
                # Stub contract for %1$s (revision %2$d)
                openapi: 3.0.3
                info:
                  title: %1$s API
                  version: "1.%2$d"
                paths:
                  /%1$s/items:
                    get:
                      summary: List items
                      responses:
                        "200":
                          description: OK
                    post:
                      summary: Create an item
                      responses:
                        "201":
                          description: Created
                        "403":
                          description: Forbidden
                """.formatted(unit, r.revision());
    }

    private String domainRules(String unit, AgentRequest r, Map<String, Boolean> inputs) {
        return markdown("domain-rules.md", r, inputs) + """
                ## Acceptance criteria

                - AC-1: `GET /%1$s/items` trả danh sách item của người dùng đăng nhập.
                - AC-2: `POST /%1$s/items` tạo item mới; người không có quyền nhận 403.
                """.formatted(unit);
    }

    private static String feature(String unit, AgentRequest r) {
        return """
                # revision %2$d (StubAgentRunner)
                Feature: %1$s items

                  @AC-1
                  Scenario: List items
                    Given a signed-in user
                    When the user calls GET /%1$s/items
                    Then the response status is 200

                  @AC-2
                  Scenario: Create an item
                    Given a signed-in user with the editor role
                    When the user calls POST /%1$s/items
                    Then the response status is 201
                """.formatted(unit, r.revision());
    }

    private static String authzFeature(String unit, AgentRequest r) {
        return """
                # revision %2$d (StubAgentRunner)
                Feature: %1$s authorization

                  @AC-2 @security
                  Scenario: Viewer cannot create items
                    Given a signed-in user with the viewer role
                    When the user calls POST /%1$s/items
                    Then the response status is 403
                """.formatted(unit, r.revision());
    }

    private static Map<String, Object> thresholds(AgentRequest r) {
        List<String> suites = new ArrayList<>(QaThresholds.DEFAULT_SUITES);
        if (r.profile() != null && !r.profile().hasUi()) {
            suites.remove("unit-fe");
        }
        Map<String, Object> t = new LinkedHashMap<>();
        t.put("revision", r.revision());
        t.put("minLineCoverage", 80);
        t.put("minBranchCoverage", 70);
        t.put("requiredSuites", suites);
        t.put("requiredSecurityTools", QaThresholds.DEFAULT_SECURITY_TOOLS);
        return t;
    }

    // ------------------------------------------------------------------ 3.6

    private static String commitSha(AgentRequest r) {
        Object sha = r.facts().get(COMMIT_SHA_FACT);
        return sha == null ? "unknown" : sha.toString();
    }

    private List<Defect> injected(AgentRequest r, boolean security) {
        return failurePlan.stream()
                .filter(f -> f.step().equals(r.step().id()) && f.revision() == r.revision())
                .filter(f -> (f.category() == DefectCategory.SECURITY) == security)
                .map(FailureInjection::toDefect)
                .toList();
    }

    private QaReport qaReport(AgentRequest r) {
        List<String> suites = new ArrayList<>(QaThresholds.DEFAULT_SUITES);
        if (r.profile() != null && !r.profile().hasUi()) {
            suites.remove("unit-fe");
        }
        Object count = r.facts().get(UNITS_COUNT_FACT);
        int units = count instanceof Number n ? n.intValue() : 1;
        int total = units * 3;
        List<Defect> defects = injected(r, false);
        return new QaReport(commitSha(r), suites, total, total - Math.min(total, defects.size()), defects);
    }

    private SecurityReport securityReport(AgentRequest r) {
        return new SecurityReport(commitSha(r), QaThresholds.DEFAULT_SECURITY_TOOLS, injected(r, true));
    }

    // ------------------------------------------------------------------ code (3.5a / 3.5b)

    /** Một file cụ thể cho output dạng mẫu, ví dụ {@code backend/**} → {@code backend/unit-1/src/index.ts}. */
    private static String concreteFile(String pattern, AgentRequest r) {
        String prefix = pattern.substring(0, pattern.indexOf('*'));
        String unit = r.unitId() == null ? "shared" : r.unitId();
        boolean frontend = prefix.startsWith("frontend/") || prefix.startsWith("tests/unit/fe/");
        if (frontend && r.profile() != null && !r.profile().hasUi()) {
            return null;
        }
        String base = prefix.contains(unit) ? prefix : prefix + unit + "/";
        String be = ext(r.techStack().getOrDefault("be.language", "typescript"));
        String fe = feExt(r.techStack().getOrDefault("fe.framework", "react"), be);
        if (prefix.startsWith("backend/")) {
            return base + "src/index." + be;
        }
        if (prefix.startsWith("frontend/")) {
            return base + "src/App." + fe;
        }
        if (prefix.startsWith("tests/unit/be/")) {
            return base + "index.test." + be;
        }
        if (prefix.startsWith("tests/unit/fe/")) {
            return base + "App.test." + fe;
        }
        if (prefix.startsWith("tests/bdd/step_bindings/")) {
            return base + "steps." + be;
        }
        if (prefix.startsWith("tests/integration-regression/")) {
            return base + "regression.test." + be;
        }
        return base + "README.md";
    }

    private static String ext(String language) {
        return switch (language.toLowerCase()) {
            case "java" -> "java";
            case "kotlin" -> "kt";
            case "python" -> "py";
            case "go" -> "go";
            case "csharp", "c#" -> "cs";
            case "javascript" -> "js";
            default -> "ts";
        };
    }

    private static String feExt(String framework, String beExt) {
        return switch (framework.toLowerCase()) {
            case "vue" -> "vue";
            case "svelte" -> "svelte";
            case "angular" -> "ts";
            default -> "ts".equals(beExt) ? "tsx" : "jsx";
        };
    }

    private static String code(String path, AgentRequest r) {
        String comment = path.endsWith(".py") ? "#" : "//";
        StringBuilder sb = new StringBuilder();
        sb.append(comment).append(" Generated by StubAgentRunner for step ").append(r.step().id())
                .append(r.unitId() == null ? "" : " unit " + r.unitId()).append(", revision ").append(r.revision()).append('\n');
        sb.append(comment).append(" Placeholder: no real agent runtime yet.\n");
        r.feedback().forEach(f -> sb.append(comment).append(" Feedback: ").append(f.replace("\n", " ")).append('\n'));
        return sb.toString();
    }

    // ------------------------------------------------------------------ markdown chung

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

    private static String json(Object doc) {
        try {
            return JSON.writeValueAsString(doc) + "\n";
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }
}
