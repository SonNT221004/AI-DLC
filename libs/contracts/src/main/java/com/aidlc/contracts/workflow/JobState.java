package com.aidlc.contracts.workflow;

/** Trạng thái tổng của job, đọc qua query {@code getStatus}. */
public enum JobState {
    /** Đang chạy giai đoạn 0 và các bước 1.1 → 2.8. */
    REQUIREMENT_GATHERING(false),
    /** Đã đẩy tài liệu + tạo Jira, chờ người duyệt (điểm duyệt 1). */
    AWAITING_DOCUMENT_APPROVAL(false),
    /** Đang chạy lại các bước theo góp ý tài liệu. */
    REVISING_DOCUMENTS(false),
    /** Đang chạy Construction (3.1 → 3.6, LOCK, Cổng G, FIX). */
    CONSTRUCTION(false),
    /** FIX vượt số lượt cho cùng một lỗi; chờ con người xử lý (signal resolveBlocked). */
    BLOCKED(false),
    /** PR đã mở, chờ review (điểm duyệt 2). */
    AWAITING_PR_REVIEW(false),
    /** PR được merge, đã ghi human-signoff và gắn tag. */
    COMPLETED(true),
    /** Người dùng bỏ cycle này (abandon); bắt đầu cycle mới bằng job mới. */
    NEEDS_NEW_CYCLE(true),
    CANCELLED(true),
    /** Lỗi không phục hồi hoặc hết thời gian chờ duyệt. */
    FAILED(true);

    private final boolean terminal;

    JobState(boolean terminal) {
        this.terminal = terminal;
    }

    public boolean isTerminal() {
        return terminal;
    }
}
