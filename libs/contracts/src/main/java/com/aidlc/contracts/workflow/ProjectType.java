package com.aidlc.contracts.workflow;

/** Phân loại dự án ở bước 0.2 Workspace Detection. */
public enum ProjectType {
    /** Dự án mới, chưa có code. */
    GREENFIELD,
    /** Dự án đã có code: chạy 2.1 Reverse Engineering, 2.2 dùng codekb. */
    BROWNFIELD
}
