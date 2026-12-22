package com.aidlc.contracts.workflow;

import static com.aidlc.contracts.support.Checks.orEmpty;

import java.time.Duration;
import java.util.Map;

/**
 * Cấu hình một job.
 *
 * @param approvalReminderInterval  nhắc người duyệt sau mỗi khoảng này khi đang chờ duyệt tài liệu / review PR
 * @param approvalTimeout           tổng thời gian chờ tối đa; hết hạn → job FAILED
 * @param maxFixAttemptsPerDefect   số lượt FIX tối đa cho cùng một lỗi trước khi BLOCKED (tài liệu BDD: 3)
 * @param maxParallelUnits          số unit chạy song song tối đa ở Construction
 * @param maxCodeTestRounds         số vòng code–test tối đa trong 3.5a cho một hành vi (truyền cho agent)
 * @param stepFlags                 bật/tắt bước CONDITIONAL không có điều kiện cụ thể (biến {@code flags.*}),
 *                                  ví dụ {@code {"2.2": true, "3.2": false}}; thiếu key = bật
 */
public record JobSettings(
        Duration approvalReminderInterval,
        Duration approvalTimeout,
        int maxFixAttemptsPerDefect,
        int maxParallelUnits,
        int maxCodeTestRounds,
        Map<String, Boolean> stepFlags) {

    public JobSettings {
        approvalReminderInterval = approvalReminderInterval == null ? Duration.ofHours(24) : approvalReminderInterval;
        approvalTimeout = approvalTimeout == null ? Duration.ofDays(14) : approvalTimeout;
        if (maxFixAttemptsPerDefect <= 0) {
            maxFixAttemptsPerDefect = 3;
        }
        if (maxParallelUnits <= 0) {
            maxParallelUnits = 4;
        }
        if (maxCodeTestRounds <= 0) {
            maxCodeTestRounds = 5;
        }
        stepFlags = orEmpty(stepFlags);
        if (approvalReminderInterval.isNegative() || approvalReminderInterval.isZero()) {
            throw new IllegalArgumentException("approvalReminderInterval must be positive");
        }
        if (approvalTimeout.compareTo(approvalReminderInterval) < 0) {
            throw new IllegalArgumentException("approvalTimeout must be >= approvalReminderInterval");
        }
    }

    public static JobSettings defaults() {
        return new JobSettings(null, null, 0, 0, 0, null);
    }

    /** Bước có bị tắt bằng cờ không. Thiếu key = bật. */
    public boolean stepEnabled(String stepId) {
        return stepFlags.getOrDefault(stepId, Boolean.TRUE);
    }
}
