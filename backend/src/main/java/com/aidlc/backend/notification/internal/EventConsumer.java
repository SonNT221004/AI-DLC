package com.aidlc.backend.notification.internal;

import com.aidlc.contracts.event.AidlcEvent;
import com.aidlc.contracts.event.AidlcEvents;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.AmqpRejectAndDontRequeueException;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.stereotype.Component;

/**
 * Consumer queue {@code notification.events}.
 * <ul>
 *   <li>Payload hỏng (không đọc được) → vào DLQ ngay, không retry.</li>
 *   <li>Lỗi khi xử lý → reject (không requeue) → DLX → queue retry (TTL) → quay lại queue chính.</li>
 *   <li>Đã retry {@code maxRetries} lần → vào DLQ, ack để không lặp vô hạn.</li>
 * </ul>
 */
@Component
class EventConsumer {

    static final String DEAD_REASON_HEADER = "aidlc-dead-reason";
    static final String ATTEMPTS_HEADER = "aidlc-retries";

    private static final Logger log = LoggerFactory.getLogger(EventConsumer.class);

    private final NotificationService service;
    private final ObjectMapper mapper;
    private final RabbitTemplate rabbit;
    private final NotificationProperties props;

    EventConsumer(NotificationService service, ObjectMapper mapper, RabbitTemplate rabbit, NotificationProperties props) {
        this.service = service;
        this.mapper = mapper;
        this.rabbit = rabbit;
        this.props = props;
    }

    @RabbitListener(queues = AidlcEvents.NOTIFICATION_QUEUE)
    void onMessage(Message message) {
        AidlcEvent event;
        try {
            event = mapper.readValue(message.getBody(), AidlcEvent.class);
        } catch (Exception e) {
            log.error("unreadable message {} → DLQ: {}", message.getMessageProperties().getMessageId(), e.getMessage());
            toDeadLetter(message, "unreadable: " + e.getMessage());
            return;
        }
        String messageId = messageId(message.getMessageProperties(), event);
        try {
            service.handle(messageId, event);
        } catch (RuntimeException e) {
            long attempts = deliveryAttempts(message.getMessageProperties());
            if (attempts >= props.maxRetries()) {
                log.error("message {} failed after {} retries → DLQ", messageId, attempts, e);
                message.getMessageProperties().setHeader(ATTEMPTS_HEADER, attempts);
                toDeadLetter(message, e.getMessage());
                return;
            }
            log.warn("message {} failed (retry {}/{}): {}", messageId, attempts + 1, props.maxRetries(), e.getMessage());
            throw new AmqpRejectAndDontRequeueException("retry later", e);
        }
    }

    /** AMQP message-id; publisher đặt bằng eventId. Thiếu thì dùng eventId trong payload. */
    static String messageId(MessageProperties props, AidlcEvent event) {
        String id = props.getMessageId();
        return id == null || id.isBlank() ? event.eventId() : id;
    }

    /** Số lần message đã bị reject khỏi queue chính (header x-death do RabbitMQ thêm). */
    static long deliveryAttempts(MessageProperties props) {
        List<Map<String, ?>> deaths = props.getXDeathHeader();
        if (deaths == null) {
            Object raw = props.getHeaders().get("x-death");
            if (!(raw instanceof List<?> list)) {
                return 0;
            }
            @SuppressWarnings("unchecked")
            List<Map<String, ?>> cast = (List<Map<String, ?>>) list;
            deaths = cast;
        }
        for (Map<String, ?> m : deaths) {
            if (m != null
                    && AidlcEvents.NOTIFICATION_QUEUE.equals(String.valueOf(m.get("queue")))
                    && "rejected".equals(String.valueOf(m.get("reason")))) {
                Object count = m.get("count");
                return count instanceof Number n ? n.longValue() : 0;
            }
        }
        return 0;
    }

    private void toDeadLetter(Message message, String reason) {
        message.getMessageProperties().setHeader(DEAD_REASON_HEADER, reason == null ? "unknown" : reason);
        rabbit.send(AidlcEvents.DEAD_LETTER_EXCHANGE, NotificationMessaging.DEAD_LETTER_QUEUE, message);
    }
}
