package com.aidlc.contracts.workflow.signal;

/** Nơi quay về khi PR bị yêu cầu sửa (tài liệu BDD, bước "Con người duyệt"). */
public enum ReviewRoute {
    /** Sửa code → 3.5a. */
    CODE,
    /** Đổi thiết kế / AC → 3.1, khóa phiên bản mới. */
    DESIGN
}
