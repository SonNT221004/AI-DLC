package com.aidlc.contracts.workflow;

import static com.aidlc.contracts.support.Checks.orEmpty;

import java.util.List;

/**
 * Trạng thái Cổng G (3.6) và vòng FIX.
 *
 * @param fixRound     số vòng FIX đã chạy (0 = chưa có)
 * @param lastPassed   kết quả lần đánh giá gần nhất; null = chưa đánh giá
 * @param commitSha    commit được đánh giá lần gần nhất
 * @param lastReasons  lý do không đạt lần gần nhất
 */
public record GateStatus(int fixRound, Boolean lastPassed, String commitSha, List<String> lastReasons) {

    public GateStatus {
        lastReasons = orEmpty(lastReasons);
    }

    public static GateStatus notEvaluated() {
        return new GateStatus(0, null, null, null);
    }
}
