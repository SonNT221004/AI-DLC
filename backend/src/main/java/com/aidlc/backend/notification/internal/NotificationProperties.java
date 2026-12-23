package com.aidlc.backend.notification.internal;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * {@code aidlc.notification.*}.
 *
 * @param retryDelay  thời gian chờ trước khi giao lại message xử lý lỗi (TTL của queue retry)
 * @param maxRetries  số lần giao lại tối đa; quá số này message vào dead-letter queue
 */
@ConfigurationProperties("aidlc.notification")
record NotificationProperties(Duration retryDelay, int maxRetries) {

    NotificationProperties {
        retryDelay = retryDelay == null ? Duration.ofSeconds(5) : retryDelay;
        maxRetries = maxRetries <= 0 ? 5 : maxRetries;
    }
}
