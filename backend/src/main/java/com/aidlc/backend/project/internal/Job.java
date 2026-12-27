package com.aidlc.backend.project.internal;

import com.aidlc.contracts.workflow.JobPhase;
import com.aidlc.contracts.workflow.JobState;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

@Entity
@Table(name = "job", schema = "project")
class Job {

    @Id
    private UUID id;

    @Column(name = "project_id", nullable = false)
    private UUID projectId;

    @Column(name = "org_id", nullable = false)
    private UUID orgId;

    @Column(nullable = false)
    private int cycle;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private JobState state;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private JobPhase phase;

    @Column(name = "current_step")
    private String currentStep;

    @Column(name = "document_revision", nullable = false)
    private int documentRevision;

    @Column(nullable = false)
    private String intent;

    @Column(name = "input_documents")
    private String inputDocumentsJson;

    @Column(name = "requested_by", nullable = false)
    private UUID requestedBy;

    @Column(name = "links_json")
    private String linksJson;

    @Column(name = "failure_reason")
    private String failureReason;

    @Column(name = "release_tag")
    private String releaseTag;

    @Column(name = "started_at", nullable = false)
    private Instant startedAt;

    @Column(name = "ended_at")
    private Instant endedAt;

    @Column(name = "last_synced_at")
    private Instant lastSyncedAt;

    protected Job() {
    }

    Job(UUID projectId, UUID orgId, int cycle, String intent, String inputDocumentsJson, UUID requestedBy, Instant now) {
        this.id = UUID.randomUUID();
        this.projectId = projectId;
        this.orgId = orgId;
        this.cycle = cycle;
        this.intent = intent;
        this.inputDocumentsJson = inputDocumentsJson;
        this.requestedBy = requestedBy;
        this.state = JobState.REQUIREMENT_GATHERING;
        this.phase = JobPhase.REQUIREMENT_GATHERING;
        this.startedAt = now;
    }

    /**
     * Cập nhật từ trạng thái Temporal. Trả về true nếu có thay đổi nhìn thấy được.
     * Job đã kết thúc không đổi nữa.
     */
    boolean sync(JobState newState, JobPhase newPhase, String step, int revision, String links, String failure,
            String tag, Instant now, boolean closed) {
        lastSyncedAt = now;
        if (endedAt != null) {
            return false;
        }
        boolean changed = state != newState || phase != newPhase || !Objects.equals(currentStep, step)
                || documentRevision != revision || !Objects.equals(linksJson, links)
                || !Objects.equals(failureReason, failure) || !Objects.equals(releaseTag, tag);
        state = newState;
        phase = newPhase;
        currentStep = step;
        documentRevision = revision;
        linksJson = links;
        failureReason = failure;
        releaseTag = tag;
        if (newState.isTerminal()) {
            currentStep = null;
            // Chỉ kết thúc job khi workflow đã đóng (JobResult có release tag, lý do cuối). Query có thể báo
            // trạng thái cuối trước khi workflow chạy xong các activity cuối (D-M9.5).
            if (closed) {
                endedAt = now;
            }
        }
        return changed;
    }

    boolean isActive() {
        return endedAt == null;
    }

    UUID id() {
        return id;
    }

    UUID projectId() {
        return projectId;
    }

    UUID orgId() {
        return orgId;
    }

    int cycle() {
        return cycle;
    }

    JobState state() {
        return state;
    }

    JobPhase phase() {
        return phase;
    }

    String currentStep() {
        return currentStep;
    }

    int documentRevision() {
        return documentRevision;
    }

    String intent() {
        return intent;
    }

    String inputDocumentsJson() {
        return inputDocumentsJson;
    }

    UUID requestedBy() {
        return requestedBy;
    }

    String linksJson() {
        return linksJson;
    }

    String failureReason() {
        return failureReason;
    }

    String releaseTag() {
        return releaseTag;
    }

    Instant startedAt() {
        return startedAt;
    }

    Instant endedAt() {
        return endedAt;
    }
}
