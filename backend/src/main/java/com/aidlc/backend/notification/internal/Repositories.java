package com.aidlc.backend.notification.internal;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;

interface NotificationRepository extends JpaRepository<Notification, UUID> {

    @Query("select n from Notification n where n.orgId = :orgId and n.recipientId = :recipientId "
            + "and (:unreadOnly = false or n.readAt is null) order by n.createdAt desc")
    List<Notification> findForRecipient(UUID orgId, UUID recipientId, boolean unreadOnly, Limit limit);

    @Query("select count(n) from Notification n where n.eventId = :eventId")
    long countByEventId(String eventId);
}

/** Bảng idempotency; chỉ có thao tác "ghi nếu chưa có". */
interface ProcessedMessageRepository extends Repository<Notification, UUID> {

    /** @return 1 nếu message chưa từng xử lý (vừa ghi), 0 nếu đã xử lý. */
    @Modifying
    @Query(value = "INSERT INTO notification.processed_message (message_id, processed_at) VALUES (:messageId, :at) "
            + "ON CONFLICT (message_id) DO NOTHING", nativeQuery = true)
    int markProcessed(String messageId, Instant at);

    @Query(value = "SELECT count(*) FROM notification.processed_message WHERE message_id = :messageId", nativeQuery = true)
    long countProcessed(String messageId);
}
