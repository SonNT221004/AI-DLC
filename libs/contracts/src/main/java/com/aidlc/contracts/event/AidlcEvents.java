package com.aidlc.contracts.event;

/** Tên exchange / queue dùng chung giữa publisher (worker) và consumer (backend). */
public final class AidlcEvents {

    private AidlcEvents() {
    }

    /** Topic exchange cho mọi event nghiệp vụ. */
    public static final String EXCHANGE = "aidlc.events";

    /** Dead-letter exchange cho queue của consumer. */
    public static final String DEAD_LETTER_EXCHANGE = "aidlc.events.dlx";

    /** Queue của Notification module. */
    public static final String NOTIFICATION_QUEUE = "notification.events";

    /** Header AMQP mang version schema của payload. */
    public static final String SCHEMA_VERSION_HEADER = "x-aidlc-schema-version";

    public static final int SCHEMA_VERSION = 1;
}
