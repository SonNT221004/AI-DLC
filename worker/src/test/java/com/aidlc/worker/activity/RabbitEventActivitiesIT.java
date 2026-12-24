package com.aidlc.worker.activity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.aidlc.contracts.event.AidlcEvent;
import com.aidlc.contracts.event.AidlcEvents;
import com.aidlc.contracts.event.EventType;
import com.aidlc.contracts.workflow.JobLinks;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.AmqpAdmin;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.amqp.rabbit.connection.CachingConnectionFactory;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.testcontainers.containers.RabbitMQContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/** Publisher thật (cấu hình application.yml: confirms, returns, mandatory) với RabbitMQ thật. */
@Testcontainers
@SpringBootTest(properties = {"aidlc.secrets.backend=memory", "aidlc.storage.backend=memory", "aidlc.worker.enabled=false"})
class RabbitEventActivitiesIT {

    @Container
    @ServiceConnection
    static final RabbitMQContainer RABBIT = new RabbitMQContainer("rabbitmq:3.13-management-alpine");

    @Autowired
    EventActivities events;

    @Autowired
    RabbitTemplate rabbit;

    @Autowired
    AmqpAdmin admin;

    @Autowired
    ObjectMapper mapper;

    static AidlcEvent event(EventType type) {
        String job = UUID.randomUUID().toString();
        return new AidlcEvent(AidlcEvent.deterministicId(job, type, 1), type, "org-1", "prj-1", job, 2, "user-1",
                new JobLinks(Map.of("intent", "https://wiki/1"), "SHOP-1", Map.of("unit-1", "SHOP-2"), "aidlc/" + job,
                        "https://github/pr/1"),
                "chi tiết tiếng Việt", Instant.now().truncatedTo(ChronoUnit.MILLIS));
    }

    /** Queue tạm bind với một routing key; xóa sau test để test khác thấy exchange không có queue. */
    String bindQueue(String routingKey) {
        String name = "test." + UUID.randomUUID();
        // Không auto-delete: receive(timeout) dùng consumer tạm, hủy consumer sẽ xóa queue auto-delete.
        Queue q = new Queue(name, false, false, false);
        admin.declareQueue(q);
        admin.declareBinding(BindingBuilder.bind(q).to(new TopicExchange(AidlcEvents.EXCHANGE)).with(routingKey));
        return name;
    }

    @Test
    void publishedEventIsConfirmedAndCarriesIdHeadersAndPayload() throws Exception {
        AidlcEvent e = event(EventType.JOB_BLOCKED);
        String queue = bindQueue(e.routingKey());
        try {
            events.publishEvent(e);
            // Activity retry: publish lại cùng event → cùng message-id (consumer bỏ bản trùng).
            events.publishEvent(e);

            Message first = rabbit.receive(queue, 5000);
            Message second = rabbit.receive(queue, 5000);
            assertThat(first).isNotNull();
            assertThat(second).isNotNull();
            var p = first.getMessageProperties();
            assertThat(p.getMessageId()).isEqualTo(e.eventId());
            assertThat(second.getMessageProperties().getMessageId()).isEqualTo(e.eventId());
            assertThat(p.getReceivedExchange()).isEqualTo(AidlcEvents.EXCHANGE);
            assertThat(p.getReceivedRoutingKey()).isEqualTo("job.blocked");
            assertThat(p.getContentType()).isEqualTo("application/json");
            assertThat(p.getReceivedDeliveryMode()).isEqualTo(MessageDeliveryMode.PERSISTENT);
            assertThat(p.getType()).isEqualTo("job.blocked");
            assertThat(p.getAppId()).isEqualTo(RabbitEventActivities.APP_ID);
            assertThat(((Number) p.getHeader(AidlcEvents.SCHEMA_VERSION_HEADER)).intValue())
                    .isEqualTo(AidlcEvents.SCHEMA_VERSION);
            // Hợp đồng với consumer: đọc lại được đúng record.
            assertThat(mapper.readValue(first.getBody(), AidlcEvent.class)).isEqualTo(e);
        } finally {
            admin.deleteQueue(queue);
        }
    }

    @Test
    void unroutableEventFailsSoTheActivityIsRetried() {
        // Không queue nào bind job.failed (consumer chưa khai báo): message bị trả về, không mất âm thầm.
        String other = bindQueue("job.blocked");
        try {
            AidlcEvent e = event(EventType.JOB_FAILED);
            assertThatThrownBy(() -> events.publishEvent(e))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("unroutable")
                    .hasMessageContaining(e.eventId());
            assertThat(rabbit.receive(other, 500)).isNull();
        } finally {
            admin.deleteQueue(other);
        }
    }

    @Test
    void brokerUnavailableFails() {
        CachingConnectionFactory cf = new CachingConnectionFactory("localhost", 1);
        cf.setPublisherConfirmType(CachingConnectionFactory.ConfirmType.CORRELATED);
        cf.setPublisherReturns(true);
        try {
            RabbitTemplate template = new RabbitTemplate(cf);
            template.setMandatory(true);
            var down = new RabbitEventActivities(template, mapper, Duration.ofSeconds(2));
            assertThatThrownBy(() -> down.publishEvent(event(EventType.JOB_FAILED)))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("cannot publish");
        } finally {
            cf.destroy();
        }
    }
}
