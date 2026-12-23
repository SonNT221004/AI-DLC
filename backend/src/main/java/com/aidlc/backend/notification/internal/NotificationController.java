package com.aidlc.backend.notification.internal;

import com.aidlc.backend.platform.security.CurrentUser;
import java.util.List;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Thông báo in-app của user hiện tại. */
@RestController
@RequestMapping("/api/orgs/{orgId}/notifications")
class NotificationController {

    private final NotificationService service;

    NotificationController(NotificationService service) {
        this.service = service;
    }

    @GetMapping
    List<Notification.NotificationView> list(@PathVariable UUID orgId,
            @RequestParam(defaultValue = "false") boolean unreadOnly,
            @RequestParam(defaultValue = "50") int limit) {
        var user = CurrentUser.requireOrg(orgId);
        return service.list(orgId, user.userId(), unreadOnly, limit);
    }

    @PostMapping("/{notificationId}/read")
    Notification.NotificationView markRead(@PathVariable UUID orgId, @PathVariable UUID notificationId) {
        var user = CurrentUser.requireOrg(orgId);
        return service.markRead(orgId, user.userId(), notificationId);
    }
}
