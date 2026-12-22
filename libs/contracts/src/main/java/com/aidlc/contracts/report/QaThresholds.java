package com.aidlc.contracts.report;

import static com.aidlc.contracts.support.Checks.orEmpty;

import java.util.List;

/**
 * Ngưỡng chất lượng chốt ở 3.2 ({@code nfr-requirements/qa-thresholds.md}, phần dữ liệu có cấu trúc).
 *
 * @param minLineCoverage    coverage dòng tối thiểu (0..100)
 * @param minBranchCoverage  coverage nhánh tối thiểu (0..100)
 * @param requiredSuites     bộ test bắt buộc phải chạy
 * @param requiredSecurityTools  công cụ bảo mật bắt buộc phải chạy
 */
public record QaThresholds(
        double minLineCoverage,
        double minBranchCoverage,
        List<String> requiredSuites,
        List<String> requiredSecurityTools) {

    public static final List<String> DEFAULT_SUITES =
            List.of("bdd", "unit-be", "unit-fe", "integration", "regression", "authz");
    public static final List<String> DEFAULT_SECURITY_TOOLS = List.of("sast", "sca", "bdd-security");

    public QaThresholds {
        requiredSuites = requiredSuites == null ? DEFAULT_SUITES : orEmpty(requiredSuites);
        requiredSecurityTools = requiredSecurityTools == null ? DEFAULT_SECURITY_TOOLS : orEmpty(requiredSecurityTools);
        if (minLineCoverage < 0 || minLineCoverage > 100 || minBranchCoverage < 0 || minBranchCoverage > 100) {
            throw new IllegalArgumentException("coverage thresholds must be within 0..100");
        }
    }

    public static QaThresholds defaults() {
        return new QaThresholds(80, 70, null, null);
    }
}
