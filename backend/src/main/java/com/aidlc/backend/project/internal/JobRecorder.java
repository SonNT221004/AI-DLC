package com.aidlc.backend.project.internal;

import com.aidlc.contracts.workflow.ArtifactRef;
import com.aidlc.contracts.workflow.JobLinks;
import com.aidlc.contracts.workflow.JobResult;
import com.aidlc.contracts.workflow.JobStatus;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Clock;
import java.util.List;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;

/**
 * Ghi trạng thái workflow vào DB: cập nhật job, lưu phiên bản tài liệu mới, ghi lịch sử.
 * Gọi trong transaction của caller.
 */
@Component
class JobRecorder {

    private final JobHistoryRepository history;
    private final DocumentVersionRepository documents;
    private final ApplicationEventPublisher events;
    private final ObjectMapper mapper;
    private final Clock clock;

    JobRecorder(JobHistoryRepository history, DocumentVersionRepository documents, ApplicationEventPublisher events,
            ObjectMapper mapper, Clock clock) {
        this.history = history;
        this.documents = documents;
        this.events = events;
        this.mapper = mapper;
        this.clock = clock;
    }

    void history(UUID jobId, String kind, String actor, String detail) {
        history.save(new JobHistoryEntry(jobId, clock.instant(), kind, actor, detail, null));
    }

    /** Ghi lịch sử có khóa chống trùng (ví dụ webhook giao lại). Trả false nếu đã ghi trước đó. */
    boolean historyOnce(UUID jobId, String kind, String actor, String detail, String dedupeKey) {
        if (history.existsByDedupeKey(dedupeKey)) {
            return false;
        }
        history.saveAndFlush(new JobHistoryEntry(jobId, clock.instant(), kind, actor, detail, dedupeKey));
        return true;
    }

    void apply(Job job, JobStatus status) {
        var before = job.state();
        boolean changed = job.sync(status.state(), status.phase(), status.currentStep(), status.documentRevision(),
                json(status.links()), status.failureReason(), job.releaseTag(), clock.instant(), false);
        for (ArtifactRef ref : status.outputs()) {
            if (!documents.exists(job.id(), ref.path(), ref.version())) {
                documents.save(new DocumentVersion(job.id(), ref, clock.instant()));
                changed = true;
            }
        }
        afterSync(job, before, changed);
    }

    void apply(Job job, JobResult result) {
        var before = job.state();
        String links = result.links().equals(JobLinks.empty()) ? job.linksJson() : json(result.links());
        boolean changed = job.sync(result.finalState(), job.phase(), null, job.documentRevision(), links,
                result.reason(), result.releaseTag(), clock.instant(), true);
        afterSync(job, before, changed);
    }

    private void afterSync(Job job, com.aidlc.contracts.workflow.JobState before, boolean changed) {
        if (before != job.state()) {
            history(job.id(), "STATE_CHANGED", "workflow", before + " → " + job.state());
        }
        if (changed) {
            events.publishEvent(new JobChanged(job.id(), "sync"));
        }
    }

    JobView view(Job job, JobStatus live) {
        return new JobView(job.id(), job.projectId(), job.orgId(), job.cycle(), job.state(), job.phase(),
                job.currentStep(), job.documentRevision(), job.intent(), readList(job.inputDocumentsJson()),
                job.requestedBy(), readLinks(job.linksJson()), job.failureReason(), job.releaseTag(),
                job.startedAt(), job.endedAt(), live);
    }

    String json(Object value) {
        try {
            return value == null ? null : mapper.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    private List<String> readList(String json) {
        try {
            return json == null ? List.of() : mapper.readValue(json, new TypeReference<List<String>>() { });
        } catch (JsonProcessingException e) {
            return List.of();
        }
    }

    private JobLinks readLinks(String json) {
        try {
            return json == null ? JobLinks.empty() : mapper.readValue(json, JobLinks.class);
        } catch (JsonProcessingException e) {
            return JobLinks.empty();
        }
    }
}
