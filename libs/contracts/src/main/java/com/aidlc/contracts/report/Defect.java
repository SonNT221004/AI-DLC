package com.aidlc.contracts.report;

import static com.aidlc.contracts.support.Checks.notBlank;
import static com.aidlc.contracts.support.Checks.notNull;

/**
 * Một lỗi có cấu trúc trong báo cáo 3.6, để orchestrator định tuyến.
 *
 * @param key       khóa ổn định của lỗi giữa các lượt chạy (ví dụ {@code unit-a:scenario:login-locked}),
 *                  dùng để đếm số lượt sửa cùng một lỗi
 * @param category  loại lỗi → tuyến sửa
 * @param severity  mức độ
 * @param unitId    unit liên quan hoặc null (lỗi tích hợp chung)
 * @param message   mô tả
 * @param location  file/scenario/endpoint liên quan hoặc null
 */
public record Defect(
        String key,
        DefectCategory category,
        Severity severity,
        String unitId,
        String message,
        String location) {

    public Defect {
        notBlank(key, "key");
        notNull(category, "category");
        notNull(severity, "severity");
        notBlank(message, "message");
    }
}
