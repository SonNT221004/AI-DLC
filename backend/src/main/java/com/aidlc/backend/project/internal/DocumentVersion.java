package com.aidlc.backend.project.internal;

import com.aidlc.contracts.workflow.ArtifactRef;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/** Một phiên bản của một file đầu ra (tài liệu) của job; nội dung nằm ở object storage. */
@Entity
@Table(name = "document_version", schema = "project")
class DocumentVersion {

    @Id
    private UUID id;

    @Column(name = "job_id", nullable = false)
    private UUID jobId;

    @Column(name = "step_id", nullable = false)
    private String stepId;

    @Column(name = "unit_id")
    private String unitId;

    @Column(nullable = false)
    private String path;

    @Column(nullable = false)
    private int version;

    @Column(name = "object_key", nullable = false)
    private String objectKey;

    private String sha256;

    @Column(name = "recorded_at", nullable = false)
    private Instant recordedAt;

    protected DocumentVersion() {
    }

    DocumentVersion(UUID jobId, ArtifactRef ref, Instant now) {
        this.id = UUID.randomUUID();
        this.jobId = jobId;
        this.stepId = ref.stepId();
        this.unitId = ref.unitId();
        this.path = ref.path();
        this.version = ref.version();
        this.objectKey = ref.objectKey();
        this.sha256 = ref.sha256();
        this.recordedAt = now;
    }

    String path() {
        return path;
    }

    int version() {
        return version;
    }

    String objectKey() {
        return objectKey;
    }

    DocumentView view() {
        return new DocumentView(stepId, unitId, path, version, objectKey, sha256, recordedAt);
    }

    record DocumentView(String stepId, String unitId, String path, int version, String objectKey, String sha256,
            Instant recordedAt) {
    }
}
