package com.aidlc.worker.workflow;

import com.aidlc.worker.activity.Failures;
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

    /** Đọc graph, giai đoạn 0 (clone repo để quét), ghi audit/trạng thái. */
    static final ActivityOptions ORCHESTRATOR = ActivityOptions.newBuilder()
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

    /** Publish event: nhanh, thử lại nhiều lần khi broker chưa sẵn sàng. */
    static final ActivityOptions EVENTS = ActivityOptions.newBuilder()
            .setStartToCloseTimeout(Duration.ofSeconds(30))
            .setRetryOptions(RetryOptions.newBuilder()
                    .setInitialInterval(Duration.ofSeconds(1))
                    .setBackoffCoefficient(2)
                    .setMaximumInterval(Duration.ofSeconds(30))
                    .setMaximumAttempts(20)
                    .build())
            .build();
}
