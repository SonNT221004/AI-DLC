package com.aidlc.worker.activity;

import com.aidlc.contracts.event.AidlcEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Publisher chỉ ghi log ({@code aidlc.events.publisher=log}): chạy worker không có RabbitMQ. */
public class LoggingEventActivities implements EventActivities {

    private static final Logger log = LoggerFactory.getLogger(LoggingEventActivities.class);

    @Override
    public void publishEvent(AidlcEvent event) {
        log.info("event {} id={} job={} detail={}", event.routingKey(), event.eventId(), event.jobId(), event.detail());
    }
}
