package com.aidlc.worker.activity;

import com.aidlc.contracts.event.AidlcEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Publisher tạm ở M4: chỉ ghi log. M6 thay bằng publisher RabbitMQ (publisher confirms,
 * {@code messageId = eventId}).
 */
public class LoggingEventActivities implements EventActivities {

    private static final Logger log = LoggerFactory.getLogger(LoggingEventActivities.class);

    @Override
    public void publishEvent(AidlcEvent event) {
        log.info("event {} id={} job={} detail={}", event.routingKey(), event.eventId(), event.jobId(), event.detail());
    }
}
