package com.aidlc.agent;

/** Lỗi khi chạy agent. {@code retryable = false}: chạy lại cũng không khỏi (ví dụ cấu hình sai). */
public class AgentException extends RuntimeException {

    private final boolean retryable;

    public AgentException(String message, boolean retryable) {
        super(message);
        this.retryable = retryable;
    }

    public AgentException(String message, boolean retryable, Throwable cause) {
        super(message, cause);
        this.retryable = retryable;
    }

    public boolean retryable() {
        return retryable;
    }
}
