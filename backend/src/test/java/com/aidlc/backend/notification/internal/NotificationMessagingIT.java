package com.aidlc.backend.notification.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.aidlc.backend.IntegrationTestBase;
import com.aidlc.contracts.event.AidlcEvent;
import com.aidlc.contracts.event.AidlcEvents;
import com.aidlc.contracts.event.EventType;
import com.aidlc.contracts.workflow.JobLinks;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageBuilder;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;

class NotificationMessagingIT extends IntegrationTestBase {

    @Autowired
    RabbitTemplate rabbit;

    @Autowired
    NotificationRepository notifications;

    @Autowired
    ProcessedMessageRepository processed;

    AidlcEvent event(EventType type, String orgId, String requestedBy) {
        return new AidlcEvent(UUID.randomUUID().toString(), type, orgId, UUID.randomUUID().toString(),
                UUID.randomUUID().toString(), 1, requestedBy,
                new JobLinks(Map.of("intent", "https://wiki/1"), "SHOP-1", Map.of(), "aidlc/x", "https://github/pr/1"),
                "chi tiết", Instant.now());
    }

    void publish(AidlcEvent e, String messageId) throws Exception {
        publishRaw(e.type().routingKey(), mapper.writeValueAsBytes(e), messageId);
    }

    void publishRaw(String routingKey, byte[] body, String messageId) {
        Message m = MessageBuilder.withBody(body)
                .setContentType(MessageProperties.CONTENT_TYPE_JSON)
                .setMessageId(messageId)
                .build();
        rabbit.send(AidlcEvents.EXCHANGE, routingKey, m);
    }

    /** Đọc DLQ tới khi gặp message có id cho trước. */
    Message awaitDeadLetter(String messageId) {
        // 5 lượt retry qua TTL; máy bận (docker compose chạy song song) có thể quá 15 giây.
        long deadline = System.currentTimeMillis() + 60_000;
        while (System.currentTimeMillis() < deadline) {
            Message m = rabbit.receive(NotificationMessaging.DEAD_LETTER_QUEUE, 1000);
            if (m != null && messageId.equals(m.getMessageProperties().getMessageId())) {
                return m;
            }
        }
        throw new AssertionError("message " + messageId + " not dead-lettered");
    }

    @Test
    void duplicateMessageCreatesNotificationsOnce() throws Exception {
        Session admin = signup();
        addMember(admin, "REVIEWER");
        addMember(admin, "MEMBER");
        AidlcEvent e = event(EventType.REQUIREMENT_GATHERING_COMPLETED, admin.orgId().toString(), admin.userId().toString());

        publish(e, e.eventId());
        publish(e, e.eventId());

        // Người nhận: REVIEWER + ADMIN (không có MEMBER).
        await().atMost(Duration.ofSeconds(10)).until(() -> notifications.countByEventId(e.eventId()) == 2);
        // Message trùng đã được xử lý xong mà không tạo thêm.
        Thread.sleep(1000);
        assertThat(notifications.countByEventId(e.eventId())).isEqualTo(2);
        assertThat(processed.countProcessed(e.eventId())).isEqualTo(1);
    }

    @Test
    void recipientsDependOnEventType() throws Exception {
        Session admin = signup();
        Session reviewer = addMember(admin, "REVIEWER");
        Session member = addMember(admin, "MEMBER");
        String org = admin.orgId().toString();

        AidlcEvent failed = event(EventType.JOB_FAILED, org, member.userId().toString());
        AidlcEvent blocked = event(EventType.JOB_BLOCKED, org, member.userId().toString());
        AidlcEvent pr = event(EventType.DEVELOPMENT_COMPLETED, org, member.userId().toString());
        publish(failed, failed.eventId());
        publish(blocked, blocked.eventId());
        publish(pr, pr.eventId());

        await().atMost(Duration.ofSeconds(10)).until(() -> notifications.countByEventId(pr.eventId()) == 2);
        assertThat(notifications.countByEventId(failed.eventId())).isEqualTo(2);    // người start + admin
        assertThat(notifications.countByEventId(blocked.eventId())).isEqualTo(3);   // người start + reviewer + admin

        // Hộp thư in-app của reviewer: chỉ thấy blocked + PR.
        var inbox = json(mvc.perform(authed(get("/api/orgs/" + org + "/notifications"), reviewer))
                .andExpect(status().isOk()).andReturn());
        assertThat(inbox.findValuesAsText("eventType")).containsExactlyInAnyOrder("job.blocked", "development.completed");
        String id = inbox.get(0).get("id").asText();

        mvc.perform(authed(post("/api/orgs/" + org + "/notifications/" + id + "/read"), member))
                .andExpect(status().isNotFound());
        mvc.perform(authed(post("/api/orgs/" + org + "/notifications/" + id + "/read"), reviewer))
                .andExpect(status().isOk()).andExpect(jsonPath("$.readAt").isNotEmpty());
        var unread = json(mvc.perform(authed(get("/api/orgs/" + org + "/notifications?unreadOnly=true"), reviewer)).andReturn());
        assertThat(unread).hasSize(1);
    }

    @Test
    void unreadablePayloadGoesStraightToDeadLetterQueue() {
        String id = "poison-" + UUID.randomUUID();
        publishRaw(EventType.JOB_FAILED.routingKey(), "not json".getBytes(), id);
        Message dead = awaitDeadLetter(id);
        assertThat((String) dead.getMessageProperties().getHeader(EventConsumer.DEAD_REASON_HEADER)).startsWith("unreadable");
    }

    @Test
    void failingMessageIsRetriedThenDeadLettered() throws Exception {
        // orgId không phải UUID → xử lý lỗi sau khi đã ghi processed_message → rollback → retry.
        AidlcEvent e = event(EventType.JOB_FAILED, "not-a-uuid", null);
        publish(e, e.eventId());

        Message dead = awaitDeadLetter(e.eventId());
        assertThat(((Number) dead.getMessageProperties().getHeader(EventConsumer.ATTEMPTS_HEADER)).longValue()).isEqualTo(2);
        assertThat(processed.countProcessed(e.eventId())).isZero();
        assertThat(notifications.countByEventId(e.eventId())).isZero();
    }
}
