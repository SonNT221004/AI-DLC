package com.aidlc.backend.userorg.internal;

import com.aidlc.backend.platform.persistence.ModuleSchema;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
class UserOrgModuleConfig {

    static final String SCHEMA = "user_org";

    @Bean
    ModuleSchema userOrgSchema() {
        return ModuleSchema.of(SCHEMA);
    }
}
