package com.aidlc.contracts.workflow.signal;

/** Cách con người xử lý job BLOCKED. */
public enum BlockedAction {
    /** Reset bộ đếm lỗi và chạy lại theo tuyến đã phân loại (kèm hướng dẫn). */
    RETRY,
    /** Chạy lại theo tuyến do con người chỉ định. */
    REROUTE,
    /** Dừng job → FAILED. */
    ABORT
}
