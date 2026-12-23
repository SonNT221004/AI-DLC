package com.aidlc.backend.notification.internal;

import com.aidlc.contracts.event.AidlcEvents;
import com.aidlc.contracts.event.EventType;
import java.util.ArrayList;
import java.util.List;
import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.Declarables;
import org.springframework.amqp.core.DirectExchange;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Topology RabbitMQ của Notification:
 *
 * <pre>
 *  aidlc.events (topic) ──[4 routing key]──▶ notification.events ──(reject)──▶ aidlc.events.dlx
 *                                                  ▲                                │ notification.events.retry
 *                                                  │ (hết TTL, qua default exchange) ▼
 *                                                  └──────────────────── notification.events.retry
 *  quá maxRetries: consumer gửi thẳng vào notification.events.dlq (qua aidlc.events.dlx, key notification.events.dlq)
 * </pre>
 */
@Configuration
@EnableConfigurationProperties(NotificationProperties.class)
class NotificationMessaging {

    static final String RETRY_QUEUE = AidlcEvents.NOTIFICATION_QUEUE + ".retry";
    static final String DEAD_LETTER_QUEUE = AidlcEvents.NOTIFICATION_QUEUE + ".dlq";

    @Bean
    Declarables notificationTopology(NotificationProperties props) {
        TopicExchange events = new TopicExchange(AidlcEvents.EXCHANGE, true, false);
        DirectExchange dlx = new DirectExchange(AidlcEvents.DEAD_LETTER_EXCHANGE, true, false);

        Queue main = QueueBuilder.durable(AidlcEvents.NOTIFICATION_QUEUE)
                .deadLetterExchange(AidlcEvents.DEAD_LETTER_EXCHANGE)
                .deadLetterRoutingKey(RETRY_QUEUE)
                .build();
        Queue retry = QueueBuilder.durable(RETRY_QUEUE)
                .ttl((int) props.retryDelay().toMillis())
                .deadLetterExchange("")
                .deadLetterRoutingKey(AidlcEvents.NOTIFICATION_QUEUE)
                .build();
        Queue dead = QueueBuilder.durable(DEAD_LETTER_QUEUE).build();

        List<org.springframework.amqp.core.Declarable> all = new ArrayList<>(List.of(events, dlx, main, retry, dead));
        for (EventType t : EventType.values()) {
            all.add(BindingBuilder.bind(main).to(events).with(t.routingKey()));
        }
        Binding retryBinding = BindingBuilder.bind(retry).to(dlx).with(RETRY_QUEUE);
        Binding deadBinding = BindingBuilder.bind(dead).to(dlx).with(DEAD_LETTER_QUEUE);
        all.add(retryBinding);
        all.add(deadBinding);
        return new Declarables(all);
    }
}
