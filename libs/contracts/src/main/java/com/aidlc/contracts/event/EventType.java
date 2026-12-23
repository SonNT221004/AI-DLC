package com.aidlc.contracts.event;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;
import java.util.Arrays;

/** Loại event trên exchange {@link AidlcEvents#EXCHANGE}; giá trị JSON = routing key. */
public enum EventType {
    /** Cuối Requirement Gathering: tài liệu đã lên Confluence, epic/task đã lên Jira. */
    REQUIREMENT_GATHERING_COMPLETED("requirement_gathering.completed"),
    /** Cuối Construction: Cổng G đạt, PR đã mở/cập nhật. */
    DEVELOPMENT_COMPLETED("development.completed"),
    /** Job lỗi không phục hồi hoặc hết thời gian chờ duyệt. */
    JOB_FAILED("job.failed"),
    /** FIX vượt số lượt cho cùng một lỗi; cần con người (Human Ask). */
    JOB_BLOCKED("job.blocked"),
    /** Nhắc người duyệt khi đang chờ duyệt tài liệu hoặc review PR quá một chu kỳ nhắc ({@code detail}: documents | pull-request). */
    APPROVAL_REMINDER("job.approval_reminder");

    private final String routingKey;

    EventType(String routingKey) {
        this.routingKey = routingKey;
    }

    @JsonValue
    public String routingKey() {
        return routingKey;
    }

    @JsonCreator
    public static EventType fromRoutingKey(String routingKey) {
        return Arrays.stream(values())
                .filter(t -> t.routingKey.equals(routingKey))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("unknown routing key: " + routingKey));
    }
}
