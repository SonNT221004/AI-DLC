package com.aidlc.contracts.report;

/** Tuyến chạy lại khi Cổng G không đạt (tài liệu BDD, bước "Phân loại lỗi"). */
public enum FixRoute {
    /** 3.5a – dev sửa BE/FE. */
    CODE,
    /** 3.5b – QA sửa step / dữ liệu test, giữ nguyên kỳ vọng đã khóa. */
    TESTS,
    /** 3.1 – sửa AC / hợp đồng, khóa phiên bản mới. */
    DESIGN
}
