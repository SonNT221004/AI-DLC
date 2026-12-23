package com.aidlc.integrations.jira;

/**
 * @param url     link {@code <site>/browse/<key>}
 * @param created lần upsert này tạo mới (false nếu cập nhật hoặc chỉ đọc)
 */
public record JiraIssue(String id, String key, String issueType, String summary, String status,
                        String parentKey, String url, boolean created) {
}
