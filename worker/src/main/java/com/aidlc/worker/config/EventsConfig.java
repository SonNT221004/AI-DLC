package com.aidlc.worker.config;

import com.aidlc.contracts.event.AidlcEvents;
import com.aidlc.worker.activity.EventActivities;
import com.aidlc.worker.activity.LoggingEventActivities;
import com.aidlc.worker.activity.RabbitEventActivities;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Duration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.core.Declarables;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Publisher event của worker: {@code aidlc.events.publisher=rabbit} (mặc định) hoặc {@code log}.
 *
 * <p>Worker chỉ khai báo exchange (để publish được kể cả khi backend chưa từng chạy). Queue, retry và DLQ
 * thuộc về consumer (backend, module notification).
 */
@Configuration
@EnableConfigurationProperties(EventsConfig.EventsProperties.class)
public class EventsConfig {

    private static final Logger log = LoggerFactory.getLogger(EventsConfig.class);

    @ConfigurationProperties("aidlc.events")
    public record EventsProperties(@DefaultValue("rabbit") String publisher, @DefaultValue("10s") Duration confirmTimeout) {
    }

    @Configuration
    @ConditionalOnProperty(name = "aidlc.events.publisher", havingValue = "rabbit", matchIfMissing = true)
    static class Rabbit {

        /** Cùng tham số với khai báo của backend (durable, không auto-delete), nên khai báo hai phía không xung đột. */
        @Bean
        Declarables eventsExchange() {
            return new Declarables(new TopicExchange(AidlcEvents.EXCHANGE, true, false));
        }

        @Bean
        EventActivities eventActivities(RabbitTemplate rabbit, ObjectMapper mapper, EventsProperties props) {
            var cf = rabbit.getConnectionFactory();
            if (!cf.isPublisherConfirms() || !cf.isPublisherReturns()) {
                throw new IllegalStateException("RabbitMQ publisher confirms and returns must be enabled "
                        + "(spring.rabbitmq.publisher-confirm-type=correlated, publisher-returns=true)");
            }
            log.info("event publisher: RabbitMQ exchange {} (confirm timeout {})", AidlcEvents.EXCHANGE,
                    props.confirmTimeout());
            return new RabbitEventActivities(rabbit, mapper, props.confirmTimeout());
        }
    }

    @Bean
    @ConditionalOnProperty(name = "aidlc.events.publisher", havingValue = "log")
    EventActivities loggingEventActivities() {
        log.warn("event publisher: log only (aidlc.events.publisher=log), no notification will be sent");
        return new LoggingEventActivities();
    }
}
