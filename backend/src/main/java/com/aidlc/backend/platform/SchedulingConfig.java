package com.aidlc.backend.platform;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/** Bật {@code @Scheduled} (dọn OAuth state, đồng bộ job). Test tắt bằng {@code aidlc.scheduling.enabled=false}. */
@Configuration
@EnableScheduling
@ConditionalOnProperty(name = "aidlc.scheduling.enabled", havingValue = "true", matchIfMissing = true)
public class SchedulingConfig {
}
