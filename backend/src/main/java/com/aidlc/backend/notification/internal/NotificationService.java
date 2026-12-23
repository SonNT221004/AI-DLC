package com.aidlc.backend.notification.internal;

import com.aidlc.backend.notification.api.JobEventReceived;
import com.aidlc.backend.platform.security.Role;
import com.aidlc.backend.platform.web.ApiException;
import com.aidlc.backend.userorg.api.MemberView;
import com.aidlc.backend.userorg.api.UserOrgApi;
import com.aidlc.contracts.event.AidlcEvent;
import java.time.Clock;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.Limit;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class NotificationService {

    private static final Logger log = LoggerFactory.getLogger(NotificationService.class);

    private final ProcessedMessageRepository processed;
    private final NotificationRepository notifications;
    private final UserOrgApi userOrg;
    private final List<NotificationChannel> channels;
    private final ApplicationEventPublisher events;
    private final Clock clock;

    NotificationService(ProcessedMessageRepository processed, NotificationRepository notifications,
            UserOrgApi userOrg, List<NotificationChannel> channels, ApplicationEventPublisher events, Clock clock) {
        this.processed = processed;
        this.notifications = notifications;
        this.userOrg = userOrg;
        this.channels = channels;
        this.events = events;
        this.clock = clock;
    }

    /**
     * Xử lý idempotent: ghi {@code processed_message} và tạo thông báo trong cùng transaction.
     * Message trùng (đã có message id) → bỏ qua. Lỗi giữa chừng → rollback cả hai, message được retry.
     *
     * @return true nếu message được xử lý lần này, false nếu là message trùng
     */
    @Transactional
    boolean handle(String messageId, AidlcEvent event) {
        if (processed.markProcessed(messageId, clock.instant()) == 0) {
            log.info("duplicate message {} ({}) ignored", messageId, event.type().routingKey());
            return false;
        }
        UUID orgId = UUID.fromString(event.orgId());
        NotificationMessage message = NotificationComposer.compose(event);
        List<MemberView> recipients = recipients(orgId, event);
        for (MemberView r : recipients) {
            for (NotificationChannel ch : channels) {
                ch.deliver(orgId, r, message);
            }
        }
        log.info("event {} ({}) → {} recipient(s)", event.eventId(), event.type().routingKey(), recipients.size());
        // Listener ở module khác nhận sau khi transaction commit.
        events.publishEvent(new JobEventReceived(event.eventId(), event.type(), event.orgId(), event.projectId(), event.jobId()));
        return true;
    }

    /**
     * Người nhận:
     * <ul>
     *   <li>tài liệu cần duyệt / PR cần review / nhắc duyệt → REVIEWER + ADMIN</li>
     *   <li>job lỗi → người start job + ADMIN</li>
     *   <li>job BLOCKED → người start job + REVIEWER + ADMIN</li>
     * </ul>
     */
    private List<MemberView> recipients(UUID orgId, AidlcEvent event) {
        Set<Role> roles = switch (event.type()) {
            case REQUIREMENT_GATHERING_COMPLETED, DEVELOPMENT_COMPLETED, JOB_BLOCKED, APPROVAL_REMINDER ->
                    EnumSet.of(Role.REVIEWER, Role.ADMIN);
            case JOB_FAILED -> EnumSet.of(Role.ADMIN);
        };
        boolean includeRequester = switch (event.type()) {
            case JOB_FAILED, JOB_BLOCKED -> true;
            default -> false;
        };
        Map<UUID, MemberView> byId = new LinkedHashMap<>();
        if (includeRequester && event.requestedBy() != null) {
            userOrg.members(orgId, Set.of()).stream()
                    .filter(m -> m.userId().toString().equals(event.requestedBy()))
                    .forEach(m -> byId.put(m.userId(), m));
        }
        userOrg.members(orgId, roles).forEach(m -> byId.putIfAbsent(m.userId(), m));
        return List.copyOf(byId.values());
    }

    @Transactional(readOnly = true)
    List<Notification.NotificationView> list(UUID orgId, UUID userId, boolean unreadOnly, int limit) {
        return notifications.findForRecipient(orgId, userId, unreadOnly, Limit.of(Math.min(Math.max(limit, 1), 200)))
                .stream().map(Notification::view).toList();
    }

    @Transactional
    Notification.NotificationView markRead(UUID orgId, UUID userId, UUID notificationId) {
        Notification n = notifications.findById(notificationId)
                .filter(x -> x.orgId().equals(orgId) && x.recipientId().equals(userId))
                .orElseThrow(() -> ApiException.notFound("notification not found"));
        n.markRead(clock.instant());
        return n.view();
    }
}
