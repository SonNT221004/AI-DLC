package com.aidlc.worker.activity;

import com.aidlc.integrations.IntegrationException;
import io.temporal.failure.ApplicationFailure;

/**
 * Đổi lỗi trong activity sang {@link ApplicationFailure} với type rõ ràng, để Temporal biết có retry hay không.
 * Lỗi không retry được (sai quyền, chưa kết nối, cấu hình sai) dừng ngay thay vì retry vô ích.
 */
public final class Failures {

    /** Cấu hình job/project sai (thiếu space Confluence, project Jira...). */
    public static final String CONFIG = "CONFIG";
    /** Agent trả output sai (thiếu file, ghi ngoài danh sách, JSON hỏng). */
    public static final String AGENT_OUTPUT_INVALID = "AGENT_OUTPUT_INVALID";
    public static final String AGENT_FAILED = "AGENT_FAILED";
    public static final String INVALID_GRAPH = "INVALID_GRAPH";

    private Failures() {
    }

    public static ApplicationFailure from(IntegrationException e) {
        String type = "INTEGRATION_" + e.kind().name();
        String message = e.system() + ": " + e.getMessage();
        return e.retryable()
                ? ApplicationFailure.newFailureWithCause(message, type, e)
                : ApplicationFailure.newNonRetryableFailureWithCause(message, type, e);
    }

    public static ApplicationFailure config(String message) {
        return ApplicationFailure.newNonRetryableFailure(message, CONFIG);
    }
}
