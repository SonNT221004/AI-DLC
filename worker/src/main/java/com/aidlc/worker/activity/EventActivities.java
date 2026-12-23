package com.aidlc.worker.activity;

import com.aidlc.contracts.event.AidlcEvent;
import io.temporal.activity.ActivityInterface;

/** Publish event nghiệp vụ (exchange {@code aidlc.events}). {@code eventId} tất định nên retry không sinh event mới. */
@ActivityInterface
public interface EventActivities {

    void publishEvent(AidlcEvent event);
}
