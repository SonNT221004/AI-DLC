package com.aidlc.backend.notification.api;

import com.aidlc.contracts.event.EventType;

/**
 * Spring application event, phát sau khi Notification xử lý xong (commit) một event từ RabbitMQ.
 * Module khác (Project: tiến độ realtime) nghe event này thay vì gắn thêm consumer.
 */
public record JobEventReceived(String eventId, EventType type, String orgId, String projectId, String jobId) {
}
