package com.aidlc.worker.construction;

import com.aidlc.contracts.report.CoverageReport;
import com.aidlc.contracts.report.Defect;
import com.aidlc.contracts.report.DefectCategory;
import com.aidlc.contracts.report.GateResult;
import com.aidlc.contracts.report.QaReport;
import com.aidlc.contracts.report.QaThresholds;
import com.aidlc.contracts.report.SecurityReport;
import com.aidlc.contracts.report.Severity;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Cổng G (tài liệu BDD, 3.6). Hàm thuần. Đạt khi:
 * <ul>
 *   <li>mọi báo cáo gắn cùng commit = đầu branch job</li>
 *   <li>đã chạy đủ bộ test và công cụ bảo mật bắt buộc</li>
 *   <li>coverage dòng / nhánh ≥ ngưỡng</li>
 *   <li>mọi scenario đạt, báo cáo QA không có lỗi</li>
 *   <li>0 lỗi security / phân quyền mức nghiêm trọng (HIGH, CRITICAL)</li>
 * </ul>
 * Không đạt thì mỗi lý do đi kèm ít nhất một lỗi có category, để FIX định tuyến.
 */
public final class QualityGate {

    public static final String QA_REPORT = "bdd-qa-report.json";
    public static final String COVERAGE_REPORT = "coverage-report.json";
    public static final String SECURITY_REPORT = "security-sast-sca-report.json";

    private QualityGate() {
    }

    public static GateResult evaluate(String headSha, QaReport qa, CoverageReport coverage, SecurityReport security,
            QaThresholds thresholds) {
        List<String> reasons = new ArrayList<>();
        Map<String, Defect> defects = new LinkedHashMap<>();

        Map<String, String> shas = new LinkedHashMap<>();
        shas.put(QA_REPORT, qa.commitSha());
        shas.put(COVERAGE_REPORT, coverage.commitSha());
        shas.put(SECURITY_REPORT, security.commitSha());
        shas.forEach((report, sha) -> {
            if (!sha.equals(headSha)) {
                reasons.add(report + " is for commit " + sha + ", not HEAD " + headSha);
                add(defects, gateDefect("gate:stale:" + report, DefectCategory.RUNNER, report + " was not produced from HEAD"));
            }
        });

        for (String suite : thresholds.requiredSuites()) {
            if (!qa.suitesRun().contains(suite)) {
                reasons.add("required suite " + suite + " was not run");
                add(defects, gateDefect("gate:suite:" + suite,
                        suite.startsWith("unit-") ? DefectCategory.CODE : DefectCategory.TEST_STEP, "suite " + suite + " missing"));
            }
        }
        for (String tool : thresholds.requiredSecurityTools()) {
            if (!security.toolsRun().contains(tool)) {
                reasons.add("required security tool " + tool + " was not run");
                add(defects, gateDefect("gate:tool:" + tool, DefectCategory.RUNNER, "security tool " + tool + " missing"));
            }
        }

        if (coverage.lineCoverage() < thresholds.minLineCoverage()) {
            reasons.add("line coverage " + coverage.lineCoverage() + "% < " + thresholds.minLineCoverage() + "%");
            add(defects, gateDefect("gate:coverage:line", DefectCategory.CODE, "line coverage below threshold"));
        }
        if (coverage.branchCoverage() < thresholds.minBranchCoverage()) {
            reasons.add("branch coverage " + coverage.branchCoverage() + "% < " + thresholds.minBranchCoverage() + "%");
            add(defects, gateDefect("gate:coverage:branch", DefectCategory.CODE, "branch coverage below threshold"));
        }

        if (qa.scenariosTotal() == 0) {
            reasons.add("no BDD scenario was run");
            add(defects, gateDefect("gate:no-scenarios", DefectCategory.TEST_STEP, "no BDD scenario was run"));
        } else if (qa.scenariosPassed() < qa.scenariosTotal()) {
            reasons.add((qa.scenariosTotal() - qa.scenariosPassed()) + " of " + qa.scenariosTotal() + " scenario(s) failed");
            if (qa.defects().isEmpty()) {
                add(defects, gateDefect("gate:scenarios", DefectCategory.CODE, "failing scenarios without a defect report"));
            }
        }
        if (!qa.defects().isEmpty()) {
            reasons.add(qa.defects().size() + " QA defect(s)");
            qa.defects().forEach(d -> add(defects, d));
        }
        List<Defect> severe = security.findings().stream().filter(d -> d.severity().isSevere()).toList();
        if (!severe.isEmpty()) {
            reasons.add(severe.size() + " severe security finding(s)");
            severe.forEach(d -> add(defects, d));
        }

        return reasons.isEmpty()
                ? new GateResult(true, headSha, List.of(), List.of())
                : new GateResult(false, headSha, reasons, List.copyOf(defects.values()));
    }

    /** Báo cáo thiếu hoặc không đọc được: Cổng G không đạt với một lỗi runner. */
    public static GateResult unreadable(String headSha, String report, String message) {
        return new GateResult(false, headSha, List.of(report + ": " + message),
                List.of(gateDefect("gate:unreadable:" + report, DefectCategory.RUNNER, report + " is missing or invalid")));
    }

    private static Defect gateDefect(String key, DefectCategory category, String message) {
        return new Defect(key, category, Severity.HIGH, null, message, null);
    }

    private static void add(Map<String, Defect> defects, Defect d) {
        defects.putIfAbsent(d.key(), d);
    }
}
