package com.aidlc.contracts.report;

import static com.aidlc.contracts.support.Checks.orEmpty;

import java.util.List;

/**
 * Kết quả Cổng G.
 *
 * @param passed     đạt hay không
 * @param commitSha  commit được đánh giá
 * @param reasons    lý do không đạt (rỗng khi đạt)
 * @param defects    lỗi cần định tuyến (gộp từ QA + security), rỗng khi đạt
 */
public record GateResult(boolean passed, String commitSha, List<String> reasons, List<Defect> defects) {

    public GateResult {
        reasons = orEmpty(reasons);
        defects = orEmpty(defects);
        if (passed && (!reasons.isEmpty() || !defects.isEmpty())) {
            throw new IllegalArgumentException("a passed gate cannot carry reasons or defects");
        }
        if (!passed && reasons.isEmpty()) {
            throw new IllegalArgumentException("a failed gate must have at least one reason");
        }
    }
}
