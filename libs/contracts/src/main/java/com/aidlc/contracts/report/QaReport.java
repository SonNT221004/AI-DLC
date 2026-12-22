package com.aidlc.contracts.report;

import static com.aidlc.contracts.support.Checks.notBlank;
import static com.aidlc.contracts.support.Checks.orEmpty;

import java.util.List;

/**
 * {@code build-and-test/bdd-qa-report.json}.
 *
 * @param commitSha        commit được kiểm tra
 * @param suitesRun        bộ test đã chạy (ví dụ {@code bdd}, {@code unit-be}, {@code unit-fe},
 *                         {@code integration}, {@code regression}, {@code authz})
 * @param scenariosTotal   tổng số scenario BDD
 * @param scenariosPassed  số scenario đạt
 * @param defects          lỗi chức năng / test / runner
 */
public record QaReport(
        String commitSha,
        List<String> suitesRun,
        int scenariosTotal,
        int scenariosPassed,
        List<Defect> defects) {

    public QaReport {
        notBlank(commitSha, "commitSha");
        suitesRun = orEmpty(suitesRun);
        defects = orEmpty(defects);
        if (scenariosPassed < 0 || scenariosTotal < 0 || scenariosPassed > scenariosTotal) {
            throw new IllegalArgumentException("invalid scenario counts");
        }
    }
}
