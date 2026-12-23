package com.aidlc.integrations;

/**
 * Lỗi khi gọi Confluence / Jira / GitHub / git. {@link #retryable()} cho activity (M4) biết có nên
 * để Temporal retry không: chỉ lỗi tạm thời (mạng, 5xx, rate limit) là retry được.
 */
public class IntegrationException extends RuntimeException {

    public enum Kind {
        /** Org chưa kết nối provider, hoặc kết nối không dùng được ở chế độ hiện tại. */
        NOT_CONNECTED,
        /** Token sai / hết hạn và không refresh được: cần kết nối lại. */
        UNAUTHORIZED,
        FORBIDDEN,
        NOT_FOUND,
        CONFLICT,
        /** Request sai (400/422) hoặc dữ liệu không hợp lệ. */
        INVALID,
        RATE_LIMITED,
        /** Mạng, timeout, 5xx. */
        UNAVAILABLE
    }

    private final String system;
    private final Kind kind;
    private final int status;

    public IntegrationException(String system, Kind kind, int status, String message, Throwable cause) {
        super(system + ": " + message, cause);
        this.system = system;
        this.kind = kind;
        this.status = status;
    }

    public IntegrationException(String system, Kind kind, String message) {
        this(system, kind, 0, message, null);
    }

    public String system() {
        return system;
    }

    public Kind kind() {
        return kind;
    }

    /** HTTP status nếu có, 0 nếu không. */
    public int status() {
        return status;
    }

    public boolean retryable() {
        return kind == Kind.RATE_LIMITED || kind == Kind.UNAVAILABLE;
    }
}
