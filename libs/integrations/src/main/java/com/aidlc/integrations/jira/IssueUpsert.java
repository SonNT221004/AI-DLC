package com.aidlc.integrations.jira;

import static com.aidlc.contracts.support.Checks.notBlank;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/**
 * @param projectKey     key project Jira (ví dụ {@code SHOP})
 * @param idempotencyKey khóa ổn định do caller đặt; issue lặp lại cùng khóa là cùng một issue
 * @param issueType      tên loại issue ({@code Epic}, {@code Task})
 * @param description    văn bản thuần, đổi sang ADF (mỗi đoạn cách nhau dòng trống là một paragraph)
 * @param parentKey      epic cha hoặc null
 */
public record IssueUpsert(String projectKey, String idempotencyKey, String issueType, String summary,
                          String description, String parentKey) {

    public static final String LABEL_PREFIX = "aidlc-";

    public IssueUpsert {
        notBlank(projectKey, "projectKey");
        notBlank(idempotencyKey, "idempotencyKey");
        notBlank(issueType, "issueType");
        notBlank(summary, "summary");
        summary = summary.length() > 255 ? summary.substring(0, 255) : summary;
        description = description == null ? "" : description;
    }

    /** Label Jira không có khoảng trắng: dùng 32 ký tự hex đầu của sha256(khóa). */
    public String idempotencyLabel() {
        return label(idempotencyKey);
    }

    public static String label(String idempotencyKey) {
        try {
            byte[] d = MessageDigest.getInstance("SHA-256").digest(idempotencyKey.getBytes(StandardCharsets.UTF_8));
            return LABEL_PREFIX + HexFormat.of().formatHex(d).substring(0, 32);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
