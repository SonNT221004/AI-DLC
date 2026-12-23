package com.aidlc.agent;

import static com.aidlc.contracts.support.Checks.notBlank;
import static com.aidlc.contracts.support.Checks.notNull;

import com.aidlc.contracts.report.Defect;
import com.aidlc.contracts.report.DefectCategory;
import com.aidlc.contracts.report.Severity;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.util.List;
import java.util.Locale;

/**
 * Một lỗi {@link StubAgentRunner} cố ý đưa vào báo cáo 3.6, để chạy được vòng FIX khi chưa có agent thật.
 *
 * <p>JSON ({@code aidlc.worker.stub-failure-plan}):
 * {@code [{"step":"3.6","revision":0,"category":"CODE","unit":"unit-1"}]}: lượt 0 của 3.6 báo một lỗi
 * CODE ở unit-1. Category SECURITY vào báo cáo security, còn lại vào báo cáo QA.
 *
 * @param step      bước báo lỗi (hiện chỉ 3.6 sinh báo cáo)
 * @param revision  lượt chạy của bước (0 = lần đầu)
 * @param category  loại lỗi → tuyến sửa
 * @param unit      unit bị lỗi; null = lỗi tích hợp chung
 * @param severity  mặc định HIGH
 * @param message   mặc định mô tả sinh tự động
 */
public record FailureInjection(String step, int revision, DefectCategory category, String unit, Severity severity,
        String message) {

    private static final ObjectMapper JSON = new ObjectMapper();

    public FailureInjection {
        notBlank(step, "step");
        notNull(category, "category");
        severity = severity == null ? Severity.HIGH : severity;
        if (revision < 0) {
            throw new IllegalArgumentException("revision must be >= 0");
        }
    }

    /** Khóa ổn định giữa các lượt: cùng (unit, category) là cùng một lỗi khi đếm số lượt FIX. */
    public Defect toDefect() {
        String scope = unit == null ? "job" : unit;
        String text = message != null ? message
                : "stub: injected " + category.name().toLowerCase(Locale.ROOT) + " defect" + (unit == null ? "" : " in " + unit);
        return new Defect(scope + ":" + category.name().toLowerCase(Locale.ROOT) + ":stub", category, severity, unit, text,
                unit == null ? null : "tests/bdd/features/" + unit + ".feature");
    }

    public static List<FailureInjection> parseList(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        try {
            return List.copyOf(JSON.readValue(json, new TypeReference<List<FailureInjection>>() {
            }));
        } catch (IOException e) {
            throw new IllegalArgumentException("invalid stub failure plan: " + e.getMessage(), e);
        }
    }
}
