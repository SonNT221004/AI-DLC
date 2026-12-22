package com.aidlc.contracts.report;

import static com.aidlc.contracts.support.Checks.orEmpty;

import java.util.List;

/**
 * {@code build-and-test/defect-triage.json}: kết quả phân loại lỗi của một vòng FIX.
 *
 * @param round          vòng FIX (1..)
 * @param commitSha      commit bị đánh giá không đạt
 * @param entries        lỗi và tuyến sửa
 * @param blocked        true nếu có lỗi vượt số lượt cho phép
 * @param blockedDefects khóa các lỗi vượt số lượt
 */
public record DefectTriage(
        int round,
        String commitSha,
        List<TriageEntry> entries,
        boolean blocked,
        List<String> blockedDefects) {

    public DefectTriage {
        entries = orEmpty(entries);
        blockedDefects = orEmpty(blockedDefects);
        if (round < 1) {
            throw new IllegalArgumentException("round must be >= 1");
        }
        if (blocked != !blockedDefects.isEmpty()) {
            throw new IllegalArgumentException("blocked must be true iff blockedDefects is not empty");
        }
    }
}
