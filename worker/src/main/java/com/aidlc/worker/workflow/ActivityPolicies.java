package com.aidlc.worker.workflow;

import com.aidlc.worker.activity.Failures;
import io.temporal.activity.ActivityCancellationType;
import io.temporal.activity.ActivityOptions;
import io.temporal.common.RetryOptions;
import java.time.Duration;

/**
 * Timeout và retry của từng nhóm activity. Lỗi đã được activity đánh dấu non-retryable
 * ({@code ApplicationFailure.newNonRetryableFailure}) dừng ngay, không chờ hết số lần.
 */
final class ActivityPolicies {

    private ActivityPolicies() {
    }

    /**
     * Activity không heartbeat thì không nhận được yêu cầu hủy: hủy job chỉ cần workflow thôi chờ (activity tự chạy
     * xong, kết quả bỏ đi). {@code ABANDON} làm đúng vậy mà không gửi RequestCancelActivityTask; với {@code TRY_CANCEL},
     * yêu cầu hủy đến đúng lúc activity vừa xong làm test server từ chối workflow task (ACTIVITY_UNKNOWN) và workflow kẹt
     * (D-M6.8). PUBLISH có heartbeat nên giữ TRY_CANCEL. M7: agent thật heartbeat thì AGENT chuyển lại TRY_CANCEL.
     */
    private static final ActivityCancellationType NO_HEARTBEAT = ActivityCancellationType.ABANDON;

    /**
     * Worker mất giữa activity thì sau thời gian này Temporal giao lại activity (heartbeat tự động,
     * {@code AutoHeartbeatInterceptor}, D-M9.3) thay vì chờ hết StartToClose.
     */
    static final Duration WORKER_LOSS = Duration.ofSeconds(30);

    /** Đọc graph, giai đoạn 0 (clone repo để quét), ghi audit/trạng thái. */
    static final ActivityOptions ORCHESTRATOR = ActivityOptions.newBuilder()
            .setCancellationType(NO_HEARTBEAT)
            .setHeartbeatTimeout(WORKER_LOSS)
            .setStartToCloseTimeout(Duration.ofMinutes(5))
            .setRetryOptions(RetryOptions.newBuilder()
                    .setInitialInterval(Duration.ofSeconds(1))
                    .setBackoffCoefficient(2)
                    .setMaximumInterval(Duration.ofSeconds(30))
                    .setMaximumAttempts(5)
                    .setDoNotRetry(Failures.INVALID_GRAPH, Failures.CONFIG)
                    .build())
            .build();

    /** Construction: LOCK, commit/push (clone repo), Cổng G, FIX, PR, signoff, Jira. */
    static final ActivityOptions CONSTRUCTION = ActivityOptions.newBuilder()
            .setCancellationType(NO_HEARTBEAT)
            .setHeartbeatTimeout(WORKER_LOSS)
            .setStartToCloseTimeout(Duration.ofMinutes(10))
            .setRetryOptions(RetryOptions.newBuilder()
                    .setInitialInterval(Duration.ofSeconds(2))
                    .setBackoffCoefficient(2)
                    .setMaximumInterval(Duration.ofMinutes(1))
                    .setMaximumAttempts(8)
                    .setDoNotRetry(Failures.CONFIG, Failures.INVALID_GRAPH)
                    .build())
            .build();

    /** Một bước agent có thể chạy lâu (LLM, sandbox). Lỗi output sai thử lại vài lần rồi dừng job. */
    static final ActivityOptions AGENT = ActivityOptions.newBuilder()
            .setCancellationType(NO_HEARTBEAT)
            .setHeartbeatTimeout(WORKER_LOSS)
            .setStartToCloseTimeout(Duration.ofMinutes(30))
            .setRetryOptions(RetryOptions.newBuilder()
                    .setInitialInterval(Duration.ofSeconds(5))
                    .setBackoffCoefficient(2)
                    .setMaximumInterval(Duration.ofMinutes(2))
                    .setMaximumAttempts(3)
                    .build())
            .build();

    /** Confluence / Jira: rate limit và 5xx thử lại lâu hơn. */
    static final ActivityOptions PUBLISH = ActivityOptions.newBuilder()
            .setStartToCloseTimeout(Duration.ofMinutes(10))
            .setHeartbeatTimeout(Duration.ofMinutes(2))
            .setRetryOptions(RetryOptions.newBuilder()
                    .setInitialInterval(Duration.ofSeconds(2))
                    .setBackoffCoefficient(2)
                    .setMaximumInterval(Duration.ofMinutes(1))
                    .setMaximumAttempts(10)
                    .setDoNotRetry(Failures.CONFIG)
                    .build())
            .build();

    /**
     * Publish event: mỗi lần thử ngắn (chờ broker confirm), thử lại tới 1 giờ khi broker chưa sẵn sàng hoặc
     * consumer chưa khai báo queue. Hết hạn thì workflow ghi audit và chạy tiếp (D-M6.4).
     */
    static final ActivityOptions EVENTS = ActivityOptions.newBuilder()
            .setCancellationType(NO_HEARTBEAT)
            .setStartToCloseTimeout(Duration.ofSeconds(30))
            .setScheduleToCloseTimeout(Duration.ofHours(1))
            .setRetryOptions(RetryOptions.newBuilder()
                    .setInitialInterval(Duration.ofSeconds(1))
                    .setBackoffCoefficient(2)
                    .setMaximumInterval(Duration.ofMinutes(1))
                    .setDoNotRetry("EVENT_SERIALIZATION")
                    .build())
            .build();
}
