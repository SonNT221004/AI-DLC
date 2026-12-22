package com.aidlc.contracts.workflow.signal;

/** Quyết định của người review Pull Request (bước "Con người duyệt" cuối Construction). */
public enum ReviewDecision {
    /** PR được merge → ghi human-signoff, gắn tag, job COMPLETED. */
    APPROVED,
    /** Yêu cầu sửa → quay về 3.5a (code) hoặc 3.1 (design), cập nhật cùng PR. */
    CHANGES_REQUESTED,
    /** Bỏ cycle này → job NEEDS_NEW_CYCLE. */
    ABANDON
}
