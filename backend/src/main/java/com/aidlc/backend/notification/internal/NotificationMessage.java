package com.aidlc.backend.notification.internal;

/** Nội dung một thông báo, độc lập với kênh gửi. */
record NotificationMessage(
        String eventId,
        String eventType,
        String projectId,
        String jobId,
        String title,
        String body,
        String link) {
}
