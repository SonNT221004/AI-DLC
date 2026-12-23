package com.aidlc.backend.project.internal;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/** Nhật ký thao tác trên job: start, signal (ai, lúc nào, nội dung), webhook, thay đổi trạng thái. */
@Entity
@Table(name = "job_history", schema = "project")
class JobHistoryEntry {

    @Id
    private UUID id;

    @Column(name = "job_id", nullable = false)
    private UUID jobId;

    @Column(nullable = false)
    private Instant at;

    @Column(nullable = false)
    private String kind;

    private String actor;

    private String detail;

    /** Thứ tự ghi (DB sinh). */
    @Column(insertable = false, updatable = false)
    private Long seq;

    @Column(name = "dedupe_key", unique = true)
    private String dedupeKey;

    protected JobHistoryEntry() {
    }

    JobHistoryEntry(UUID jobId, Instant at, String kind, String actor, String detail, String dedupeKey) {
        this.id = UUID.randomUUID();
        this.jobId = jobId;
        this.at = at;
        this.kind = kind;
        this.actor = actor;
        this.detail = detail;
        this.dedupeKey = dedupeKey;
    }

    HistoryView view() {
        return new HistoryView(at, kind, actor, detail);
    }

    record HistoryView(Instant at, String kind, String actor, String detail) {
    }
}
