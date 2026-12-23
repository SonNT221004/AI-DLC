package com.aidlc.backend.platform.persistence;

import java.util.Comparator;
import java.util.List;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.InitializingBean;

/**
 * Chạy Flyway riêng cho từng module: mỗi schema có bảng {@code flyway_schema_history} của mình,
 * nên version migration của module này không đụng module khác, và khi tách service chỉ cần mang
 * theo schema + thư mục migration.
 */
public class ModuleSchemaMigrator implements InitializingBean {

    private static final Logger log = LoggerFactory.getLogger(ModuleSchemaMigrator.class);

    private final DataSource dataSource;
    private final List<ModuleSchema> schemas;

    public ModuleSchemaMigrator(DataSource dataSource, List<ModuleSchema> schemas) {
        this.dataSource = dataSource;
        this.schemas = schemas.stream().sorted(Comparator.comparing(ModuleSchema::schema)).toList();
    }

    @Override
    public void afterPropertiesSet() {
        for (ModuleSchema s : schemas) {
            var result = Flyway.configure()
                    .dataSource(dataSource)
                    .schemas(s.schema())
                    .defaultSchema(s.schema())
                    .createSchemas(true)
                    .locations(s.location())
                    .load()
                    .migrate();
            log.info("Flyway schema {}: {} migration(s) applied, now at {}",
                    s.schema(), result.migrationsExecuted, result.targetSchemaVersion);
        }
    }

    public List<ModuleSchema> schemas() {
        return schemas;
    }
}
