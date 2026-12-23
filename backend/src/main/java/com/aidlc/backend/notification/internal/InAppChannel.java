package com.aidlc.backend.notification.internal;

import com.aidlc.backend.userorg.api.MemberView;
import java.time.Clock;
import java.util.UUID;
import org.springframework.stereotype.Component;

/** Thông báo trong web app: lưu vào bảng notification. */
@Component
class InAppChannel implements NotificationChannel {

    private final NotificationRepository notifications;
    private final Clock clock;

    InAppChannel(NotificationRepository notifications, Clock clock) {
        this.notifications = notifications;
        this.clock = clock;
    }

    @Override
    public String name() {
        return "in-app";
    }

    @Override
    public void deliver(UUID orgId, MemberView recipient, NotificationMessage message) {
        notifications.save(new Notification(orgId, recipient.userId(), message, clock.instant()));
    }
}
