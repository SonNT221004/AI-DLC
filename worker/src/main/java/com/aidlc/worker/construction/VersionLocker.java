package com.aidlc.worker.construction;

import com.aidlc.contracts.report.QaThresholds;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Kiểm tra trước khi khóa phiên bản một unit (bước LOCK, tài liệu BDD). Hàm thuần.
 *
 * <ul>
 *   <li>3.1 phải có {@code .feature} (≥ 1 scenario), {@code domain-rules.md}, {@code api-contract.yaml}
 *       (YAML có {@code paths}), {@code baseline-check.json} với {@code runnerReady = true}</li>
 *   <li>Mỗi AC ({@code AC-<n>} trong domain-rules) có scenario gắn tag {@code @AC-<n>}</li>
 *   <li>Mỗi endpoint mà AC / scenario / mock tham chiếu ({@code GET /path}) có trong contract</li>
 *   <li>3.2 (nếu chạy): {@code qa-thresholds.json} hợp lệ, có bộ {@code bdd}; {@code tech-stack.json} có
 *       {@code be.language}, và {@code fe.framework} khi dự án có UI</li>
 * </ul>
 */
public final class VersionLocker {

    private static final ObjectMapper JSON = new ObjectMapper()
            .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);
    private static final ObjectMapper YAML = new ObjectMapper(new YAMLFactory());
    private static final Pattern AC = Pattern.compile("\\bAC-(\\d+)\\b");
    private static final Pattern TAG = Pattern.compile("@AC-(\\d+)\\b");
    private static final Pattern SCENARIO = Pattern.compile("(?m)^\\s*Scenario( Outline)?:");
    private static final Pattern ENDPOINT = Pattern.compile("\\b(GET|POST|PUT|PATCH|DELETE)\\s+(/[A-Za-z0-9_\\-./{}]*)");
    private static final Set<String> METHODS = Set.of("get", "post", "put", "patch", "delete", "head", "options");

    /** Một lỗi đối chiếu và bước cần chạy lại để sửa. */
    public record Problem(String stepId, String message) {
    }

    public record Check(List<Problem> problems, List<String> baselinePassed) {
        public boolean passed() {
            return problems.isEmpty();
        }
    }

    private VersionLocker() {
    }

    public static String base(String unitId) {
        return "aidlc-docs/construction/" + unitId + "/";
    }

    public static String featurePath(String unitId) {
        return "tests/bdd/features/" + unitId + ".feature";
    }

    public static String lockPath(String unitId) {
        return base(unitId) + "version-lock.json";
    }

    /**
     * @param files nội dung các file 3.1–3.3 của unit (đường dẫn → nội dung)
     */
    public static Check check(String unitId, Map<String, String> files, boolean hasUi) {
        List<Problem> problems = new ArrayList<>();
        String fd = base(unitId) + "functional-design/";
        String feature = files.get(featurePath(unitId));
        String rules = files.get(fd + "domain-rules.md");
        String contract = files.get(fd + "api-contract.yaml");
        String baseline = files.get(fd + "baseline-check.json");
        String mocks = files.get(fd + "mock-fixtures.json");

        for (String required : List.of(featurePath(unitId), fd + "domain-rules.md", fd + "api-contract.yaml",
                fd + "baseline-check.json")) {
            if (files.get(required) == null) {
                problems.add(new Problem("3.1", "missing " + required));
            }
        }

        Set<String> endpoints = null;
        if (contract != null) {
            try {
                endpoints = endpoints(YAML.readTree(contract));
            } catch (IOException | IllegalArgumentException e) {
                problems.add(new Problem("3.1", "api-contract.yaml: " + e.getMessage()));
            }
        }

        Set<String> tags = new TreeSet<>();
        if (feature != null) {
            if (!feature.contains("Feature:") || !SCENARIO.matcher(feature).find()) {
                problems.add(new Problem("3.1", featurePath(unitId) + " has no Feature with at least one Scenario"));
            }
            find(TAG, feature, 1).forEach(tags::add);
        }
        if (rules != null) {
            Set<String> acs = new TreeSet<>(find(AC, rules, 1));
            if (acs.isEmpty()) {
                problems.add(new Problem("3.1", "domain-rules.md defines no acceptance criteria (AC-<n>)"));
            }
            for (String ac : acs) {
                if (!tags.contains(ac)) {
                    problems.add(new Problem("3.1", "AC-" + ac + " has no scenario tagged @AC-" + ac));
                }
            }
        }

        if (endpoints != null) {
            Set<String> referenced = new LinkedHashSet<>();
            if (rules != null) {
                referenced.addAll(endpointRefs(rules));
            }
            if (feature != null) {
                referenced.addAll(endpointRefs(feature));
            }
            if (mocks != null) {
                try {
                    for (JsonNode f : JSON.readTree(mocks).path("fixtures")) {
                        referenced.addAll(endpointRefs(f.path("endpoint").asText("")));
                    }
                } catch (IOException e) {
                    problems.add(new Problem("3.1", "mock-fixtures.json: " + e.getMessage()));
                }
            }
            for (String ref : referenced) {
                if (!endpoints.contains(ref)) {
                    problems.add(new Problem("3.1", "endpoint " + ref + " is referenced but not in api-contract.yaml"));
                }
            }
        }

        List<String> baselinePassed = new ArrayList<>();
        if (baseline != null) {
            try {
                JsonNode b = JSON.readTree(baseline);
                if (!b.path("runnerReady").asBoolean(false)) {
                    problems.add(new Problem("3.1", "baseline-check.json: runner/steps/data are not ready on the baseline"));
                }
                for (JsonNode s : b.path("scenarios")) {
                    if (s.path("passedOnBaseline").asBoolean(false)) {
                        baselinePassed.add(s.path("id").asText());
                    }
                }
            } catch (IOException e) {
                problems.add(new Problem("3.1", "baseline-check.json: " + e.getMessage()));
            }
        }

        String nfr = base(unitId) + "nfr-requirements/";
        String thresholds = files.get(nfr + "qa-thresholds.json");
        if (thresholds != null) {
            try {
                QaThresholds t = JSON.readValue(thresholds, QaThresholds.class);
                if (!t.requiredSuites().contains("bdd")) {
                    problems.add(new Problem("3.2", "qa-thresholds.json: requiredSuites must include bdd"));
                }
            } catch (IOException | IllegalArgumentException e) {
                problems.add(new Problem("3.2", "qa-thresholds.json: " + rootMessage(e)));
            }
        }
        String stack = files.get(nfr + "tech-stack.json");
        if (stack != null) {
            try {
                JsonNode s = JSON.readTree(stack);
                if (s.path("be.language").asText("").isBlank()) {
                    problems.add(new Problem("3.2", "tech-stack.json: be.language is required"));
                }
                if (hasUi && s.path("fe.framework").asText("").isBlank()) {
                    problems.add(new Problem("3.2", "tech-stack.json: fe.framework is required for a project with UI"));
                }
            } catch (IOException e) {
                problems.add(new Problem("3.2", "tech-stack.json: " + e.getMessage()));
            }
        }
        return new Check(List.copyOf(problems), List.copyOf(baselinePassed));
    }

    static Set<String> endpoints(JsonNode contract) {
        JsonNode paths = contract == null ? null : contract.get("paths");
        if (paths == null || !paths.isObject()) {
            throw new IllegalArgumentException("no paths section");
        }
        Set<String> out = new TreeSet<>();
        for (Iterator<Map.Entry<String, JsonNode>> it = paths.fields(); it.hasNext(); ) {
            var path = it.next();
            for (Iterator<String> m = path.getValue().fieldNames(); m.hasNext(); ) {
                String method = m.next();
                if (METHODS.contains(method.toLowerCase())) {
                    out.add(method.toUpperCase() + " " + path.getKey());
                }
            }
        }
        return out;
    }

    static List<String> endpointRefs(String text) {
        List<String> out = new ArrayList<>();
        Matcher m = ENDPOINT.matcher(text);
        while (m.find()) {
            String path = m.group(2);
            while (path.length() > 1 && (path.endsWith(".") || path.endsWith("/"))) {
                path = path.substring(0, path.length() - 1);
            }
            out.add(m.group(1) + " " + path);
        }
        return out;
    }

    private static List<String> find(Pattern p, String text, int group) {
        List<String> out = new ArrayList<>();
        Matcher m = p.matcher(text);
        while (m.find()) {
            out.add(m.group(group));
        }
        return out;
    }

    private static String rootMessage(Throwable e) {
        Throwable t = e;
        while (t.getCause() != null) {
            t = t.getCause();
        }
        return t.getMessage();
    }
}
