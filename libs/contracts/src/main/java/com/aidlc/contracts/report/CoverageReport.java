package com.aidlc.contracts.report;

import static com.aidlc.contracts.support.Checks.notBlank;

/**
 * {@code build-and-test/coverage-report.json}. Tỷ lệ trong khoảng 0..100.
 */
public record CoverageReport(String commitSha, double lineCoverage, double branchCoverage) {

    public CoverageReport {
        notBlank(commitSha, "commitSha");
        checkPercent(lineCoverage, "lineCoverage");
        checkPercent(branchCoverage, "branchCoverage");
    }

    private static void checkPercent(double value, String name) {
        if (value < 0 || value > 100) {
            throw new IllegalArgumentException(name + " must be within 0..100");
        }
    }
}
