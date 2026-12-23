package com.aidlc.backend.connection.api;

public enum ConnectionStatus {
    CONNECTED,
    /** Token không dùng được (refresh thất bại); cần kết nối lại. */
    ERROR
}
