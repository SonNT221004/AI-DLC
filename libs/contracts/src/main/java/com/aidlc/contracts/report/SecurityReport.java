package com.aidlc.contracts.report;

import static com.aidlc.contracts.support.Checks.notBlank;
import static com.aidlc.contracts.support.Checks.orEmpty;

import java.util.List;

/**
 * {@code build-and-test/security-sast-sca-report.json}.
 *
 * @param commitSha  commit được quét
 * @param toolsRun   ví dụ {@code sast}, {@code sca}, {@code bdd-security}
 * @param findings   lỗi bảo mật / phân quyền (category SECURITY)
 */
public record SecurityReport(String commitSha, List<String> toolsRun, List<Defect> findings) {

    public SecurityReport {
        notBlank(commitSha, "commitSha");
        toolsRun = orEmpty(toolsRun);
        findings = orEmpty(findings);
    }
}
