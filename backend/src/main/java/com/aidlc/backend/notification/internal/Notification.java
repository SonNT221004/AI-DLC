package com.aidlc.backend.notification.internal;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "notification", schema = "notification")
class Notification {

    @Id
    private UUID id;

    @Column(name = "org_id", nullable = false)
    private UUID orgId;

    @Column(name = "recipient_id", nullable = false)
    private UUID recipientId;

    @Column(name = "event_id", nullable = false)
    private String eventId;

    @Column(name = "event_type", nullable = false)
    private String eventType;

    @Column(name = "project_id")
    private String projectId;

    @Column(name = "job_id")
    private String jobId;

    @Column(nullable = false)
    private String title;

    @Column(nullable = false)
    private String body;

    private String link;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "read_at")
    private Instant readAt;

    protected Notification() {
    }

    Notification(UUID orgId, UUID recipientId, NotificationMessage msg, Instant now) {
        this.id = UUID.randomUUID();
        this.orgId = orgId;
        this.recipientId = recipientId;
        this.eventId = msg.eventId();
        this.eventType = msg.eventType();
        this.projectId = msg.projectId();
        this.jobId = msg.jobId();
        this.title = msg.title();
        this.body = msg.body();
        this.link = msg.link();
        this.createdAt = now;
    }

    void markRead(Instant now) {
        if (readAt == null) {
            readAt = now;
        }
    }

    UUID orgId() {
        return orgId;
    }

    UUID recipientId() {
        return recipientId;
    }

    NotificationView view() {
        return new NotificationView(id, eventType, projectId, jobId, title, body, link, createdAt, readAt);
    }

    record NotificationView(UUID id, String eventType, String projectId, String jobId, String title, String body,
            String link, Instant createdAt, Instant readAt) {
    }
}
