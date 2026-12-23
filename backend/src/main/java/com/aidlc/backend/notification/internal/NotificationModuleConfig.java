package com.aidlc.backend.notification.internal;

import com.aidlc.backend.platform.persistence.ModuleSchema;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
class NotificationModuleConfig {

    @Bean
    ModuleSchema notificationSchema() {
        return ModuleSchema.of("notification");
    }
}
