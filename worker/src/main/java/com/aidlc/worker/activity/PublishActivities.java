package com.aidlc.worker.activity;

import io.temporal.activity.ActivityInterface;

/** Đẩy kết quả ra Confluence / Jira. Mọi thao tác idempotent: chạy lại không tạo trùng. */
@ActivityInterface
public interface PublishActivities {

    /** Upsert một trang gốc cho job và một trang con cho mỗi tài liệu. */
    PublishedPages publishDocuments(PublishDocumentsInput input);

    /** Upsert epic cho job và một task cho mỗi unit (khóa {@code <jobId>:epic}, {@code <jobId>:<unitId>}). */
    JiraSynced syncJira(SyncJiraInput input);
}
