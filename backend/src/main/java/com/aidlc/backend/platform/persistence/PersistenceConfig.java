package com.aidlc.backend.platform.persistence;

import java.util.List;
import javax.sql.DataSource;
import org.springframework.boot.autoconfigure.orm.jpa.EntityManagerFactoryDependsOnPostProcessor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;

/**
 * Flyway auto-config của Spring Boot bị tắt ({@code spring.flyway.enabled=false}); thay bằng
 * {@link ModuleSchemaMigrator} chạy migration từng module trước khi JPA khởi tạo (để
 * {@code ddl-auto=validate} kiểm tra trên schema đã migrate).
 */
@Configuration
@Import(PersistenceConfig.MigrateBeforeJpa.class)
public class PersistenceConfig {

    public static final String MIGRATOR_BEAN = "moduleSchemaMigrator";

    @Bean(MIGRATOR_BEAN)
    ModuleSchemaMigrator moduleSchemaMigrator(DataSource dataSource, List<ModuleSchema> schemas) {
        return new ModuleSchemaMigrator(dataSource, schemas);
    }

    static class MigrateBeforeJpa extends EntityManagerFactoryDependsOnPostProcessor {
        MigrateBeforeJpa() {
            super(MIGRATOR_BEAN);
        }
    }
}
