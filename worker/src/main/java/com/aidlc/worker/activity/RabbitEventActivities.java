package com.aidlc.worker.activity;

import com.aidlc.contracts.event.AidlcEvent;
import com.aidlc.contracts.event.AidlcEvents;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.temporal.failure.ApplicationFailure;
import java.time.Duration;
import java.util.Date;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.AmqpException;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageBuilder;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.core.ReturnedMessage;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;

/**
 * Publish event lên exchange {@value AidlcEvents#EXCHANGE}, routing key = loại event.
 *
 * <ul>
 *   <li>{@code message-id = eventId} (tất định), consumer chống trùng theo id này: activity retry
 *       hoặc broker giao lại không sinh notification mới.</li>
 *   <li>Message persistent, content-type JSON, header {@value AidlcEvents#SCHEMA_VERSION_HEADER}.</li>
 *   <li>Chỉ trả về khi broker <b>ack</b>. Nack, message không vào được queue nào (mandatory, bị trả về),
 *       mất kết nối hay quá {@code confirmTimeout} → ném lỗi để Temporal retry activity.</li>
 * </ul>
 */
public class RabbitEventActivities implements EventActivities {

    static final String APP_ID = "aidlc-worker";

    private static final Logger log = LoggerFactory.getLogger(RabbitEventActivities.class);

    private final RabbitTemplate rabbit;
    private final ObjectMapper mapper;
    private final Duration confirmTimeout;

    public RabbitEventActivities(RabbitTemplate rabbit, ObjectMapper mapper, Duration confirmTimeout) {
        this.rabbit = rabbit;
        this.mapper = mapper;
        this.confirmTimeout = confirmTimeout;
    }

    @Override
    public void publishEvent(AidlcEvent event) {
        Message message = toMessage(event);
        CorrelationData correlation = new CorrelationData(event.eventId());
        try {
            rabbit.send(AidlcEvents.EXCHANGE, event.routingKey(), message, correlation);
        } catch (AmqpException e) {
            throw new IllegalStateException("cannot publish " + describe(event) + ": " + e.getMessage(), e);
        }
        CorrelationData.Confirm confirm;
        try {
            confirm = correlation.getFuture().get(confirmTimeout.toMillis(), TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            throw new IllegalStateException("no broker confirm for " + describe(event) + " within " + confirmTimeout, e);
        } catch (ExecutionException e) {
            throw new IllegalStateException("broker confirm failed for " + describe(event) + ": " + e.getCause(), e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("interrupted while waiting for confirm of " + describe(event), e);
        }
        // Spring AMQP đặt returned trước khi hoàn tất future khi bật cả confirm lẫn return.
        ReturnedMessage returned = correlation.getReturned();
        if (returned != null) {
            throw new IllegalStateException("event " + describe(event) + " is unroutable (" + returned.getReplyCode()
                    + " " + returned.getReplyText() + "): no queue bound to " + event.routingKey());
        }
        if (!confirm.isAck()) {
            throw new IllegalStateException("broker nacked " + describe(event) + ": " + confirm.getReason());
        }
        log.info("event {} id={} job={} published", event.routingKey(), event.eventId(), event.jobId());
    }

    Message toMessage(AidlcEvent event) {
        byte[] body;
        try {
            body = mapper.writeValueAsBytes(event);
        } catch (JsonProcessingException e) {
            // Lỗi dữ liệu, retry không giúp được.
            throw ApplicationFailure.newNonRetryableFailureWithCause("cannot serialize " + describe(event),
                    "EVENT_SERIALIZATION", e);
        }
        return MessageBuilder.withBody(body)
                .setContentType(MessageProperties.CONTENT_TYPE_JSON)
                .setContentEncoding("UTF-8")
                .setMessageId(event.eventId())
                .setType(event.routingKey())
                .setAppId(APP_ID)
                .setTimestamp(Date.from(event.occurredAt()))
                .setDeliveryMode(MessageDeliveryMode.PERSISTENT)
                .setHeader(AidlcEvents.SCHEMA_VERSION_HEADER, AidlcEvents.SCHEMA_VERSION)
                .build();
    }

    private static String describe(AidlcEvent event) {
        return event.routingKey() + " " + event.eventId();
    }
}
