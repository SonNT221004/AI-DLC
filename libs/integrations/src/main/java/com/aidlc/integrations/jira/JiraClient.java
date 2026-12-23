package com.aidlc.integrations.jira;

import java.util.Optional;

/**
 * Jira của org. Idempotent theo {@link IssueUpsert#idempotencyKey()} (ví dụ {@code <jobId>:epic},
 * {@code <jobId>:<unitId>}), lưu thành label {@link IssueUpsert#idempotencyLabel()} trên issue.
 */
public interface JiraClient {

    String EPIC = "Epic";
    String TASK = "Task";

    Optional<JiraIssue> findByIdempotencyKey(String projectKey, String idempotencyKey);

    /** Tạo issue nếu chưa có, ngược lại cập nhật summary/description. */
    JiraIssue upsertIssue(IssueUpsert request);

    /** Chuyển issue sang trạng thái tên {@code status}; đã ở trạng thái đó → không làm gì. */
    JiraIssue transition(String issueKey, String status);

    default JiraIssue upsertEpic(String projectKey, String idempotencyKey, String summary, String description) {
        return upsertIssue(new IssueUpsert(projectKey, idempotencyKey, EPIC, summary, description, null));
    }

    default JiraIssue upsertTask(String projectKey, String idempotencyKey, String summary, String description, String epicKey) {
        return upsertIssue(new IssueUpsert(projectKey, idempotencyKey, TASK, summary, description, epicKey));
    }
}
