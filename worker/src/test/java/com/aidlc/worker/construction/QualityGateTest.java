package com.aidlc.worker.construction;

import static org.assertj.core.api.Assertions.assertThat;

import com.aidlc.contracts.report.CoverageReport;
import com.aidlc.contracts.report.Defect;
import com.aidlc.contracts.report.DefectCategory;
import com.aidlc.contracts.report.GateResult;
import com.aidlc.contracts.report.QaReport;
import com.aidlc.contracts.report.QaThresholds;
import com.aidlc.contracts.report.SecurityReport;
import com.aidlc.contracts.report.Severity;
import java.util.List;
import org.junit.jupiter.api.Test;

class QualityGateTest {

    static final String HEAD = "abc123";
    final QaThresholds thresholds = QaThresholds.defaults();

    QaReport qa(String sha, List<Defect> defects) {
        return new QaReport(sha, QaThresholds.DEFAULT_SUITES, 6, 6 - defects.size(), defects);
    }

    SecurityReport sec(List<Defect> findings) {
        return new SecurityReport(HEAD, QaThresholds.DEFAULT_SECURITY_TOOLS, findings);
    }

    @Test
    void passesWhenAllReportsMatchHeadAndThresholds() {
        GateResult g = QualityGate.evaluate(HEAD, qa(HEAD, List.of()), new CoverageReport(HEAD, 85, 75),
                sec(List.of(new Defect("s:low", DefectCategory.SECURITY, Severity.LOW, "u1", "minor header", null))), thresholds);
        assertThat(g.passed()).isTrue();
        assertThat(g.commitSha()).isEqualTo(HEAD);
    }

    @Test
    void staleReportFailsWithRunnerDefect() {
        GateResult g = QualityGate.evaluate(HEAD, qa("old", List.of()), new CoverageReport(HEAD, 85, 75), sec(List.of()), thresholds);
        assertThat(g.passed()).isFalse();
        assertThat(g.reasons()).anyMatch(r -> r.contains("not HEAD"));
        assertThat(g.defects()).extracting(Defect::category).containsExactly(DefectCategory.RUNNER);
    }

    @Test
    void coverageMissingSuitesQaDefectsAndSevereFindingsAllFail() {
        Defect bug = new Defect("u1:login", DefectCategory.CODE, Severity.HIGH, "u1", "login returns 500", null);
        Defect idor = new Defect("u2:idor", DefectCategory.SECURITY, Severity.CRITICAL, "u2", "IDOR on /orders/{id}", null);
        QaReport qa = new QaReport(HEAD, List.of("bdd", "unit-be"), 6, 5, List.of(bug));
        GateResult g = QualityGate.evaluate(HEAD, qa, new CoverageReport(HEAD, 60, 75), sec(List.of(idor)), thresholds);
        assertThat(g.passed()).isFalse();
        assertThat(g.defects()).extracting(Defect::key)
                .contains("u1:login", "u2:idor", "gate:coverage:line", "gate:suite:unit-fe", "gate:suite:integration");
        assertThat(g.defects()).filteredOn(d -> d.key().equals("gate:suite:unit-fe"))
                .extracting(Defect::category).containsExactly(DefectCategory.CODE);
        assertThat(g.defects()).filteredOn(d -> d.key().equals("gate:suite:integration"))
                .extracting(Defect::category).containsExactly(DefectCategory.TEST_STEP);
    }

    @Test
    void failingScenariosWithoutDefectStillFail() {
        QaReport qa = new QaReport(HEAD, QaThresholds.DEFAULT_SUITES, 6, 4, List.of());
        GateResult g = QualityGate.evaluate(HEAD, qa, new CoverageReport(HEAD, 85, 75), sec(List.of()), thresholds);
        assertThat(g.passed()).isFalse();
        assertThat(g.defects()).extracting(Defect::key).containsExactly("gate:scenarios");
    }
}
