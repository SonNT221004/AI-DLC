package com.aidlc.contracts.event;

import static com.aidlc.contracts.support.Checks.notBlank;
import static com.aidlc.contracts.support.Checks.notNull;

import com.aidlc.contracts.workflow.JobLinks;
import java.time.Instant;

/**
 * Payload event trên RabbitMQ. {@code eventId} đồng thời là AMQP {@code message-id}; consumer
 * xử lý idempotent theo id này vì message có thể bị giao trùng.
 *
 * <p>{@code eventId} phải tất định cho một lần publish logic (ví dụ {@code jobId + ":" + type + ":" + lượt}),
 * để activity publish retry không sinh event mới.
 *
 * @param eventId     id duy nhất, tất định
 * @param type        loại event (= routing key)
 * @param orgId       org
 * @param projectId   dự án
 * @param jobId       job
 * @param cycle       cycle của dự án
 * @param requestedBy user đã start job (người nhận thông báo job.failed / job.blocked)
 * @param links       link tài liệu Confluence / Jira / PR
 * @param detail      thông tin thêm (lý do lỗi, lỗi bị BLOCKED) hoặc null
 * @param occurredAt  thời điểm xảy ra (thời gian workflow)
 */
public record AidlcEvent(
        String eventId,
        EventType type,
        String orgId,
        String projectId,
        String jobId,
        int cycle,
        String requestedBy,
        JobLinks links,
        String detail,
        Instant occurredAt) {

    public AidlcEvent {
        notBlank(eventId, "eventId");
        notNull(type, "type");
        notBlank(orgId, "orgId");
        notBlank(projectId, "projectId");
        notBlank(jobId, "jobId");
        notNull(occurredAt, "occurredAt");
        links = links == null ? JobLinks.empty() : links;
    }

    public String routingKey() {
        return type.routingKey();
    }

    /** Id tất định cho lần publish thứ {@code sequence} của loại event này trong job. */
    public static String deterministicId(String jobId, EventType type, int sequence) {
        return jobId + ":" + type.routingKey() + ":" + sequence;
    }
}
