package com.aidlc.backend;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static org.assertj.core.api.Assertions.assertThat;

import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.lang.ArchCondition;
import com.tngtech.archunit.lang.ConditionEvents;
import com.tngtech.archunit.lang.SimpleConditionEvent;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import java.io.IOException;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;

/**
 * Mỗi module chỉ đụng tới schema của mình:
 * <ul>
 *   <li>entity khai báo {@code @Table(schema)} đúng schema của module</li>
 *   <li>entity và repository không được dùng từ module khác (ArchUnit)</li>
 *   <li>SQL native trong {@code @Query} và file migration không nhắc schema của module khác</li>
 * </ul>
 */
class SchemaBoundaryTest {

    static final String ROOT = "com.aidlc.backend";

    /** module (package) → schema. */
    static final Map<String, String> SCHEMAS = Map.of(
            "userorg", "user_org",
            "project", "project",
            "connection", "connection",
            "notification", "notification");

    static final JavaClasses CLASSES = new ClassFileImporter()
            .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
            .importPackages(ROOT);

    static String moduleOf(JavaClass c) {
        if (!c.getPackageName().startsWith(ROOT + ".")) {
            return "";
        }
        String rest = c.getPackageName().substring(ROOT.length() + 1);
        int dot = rest.indexOf('.');
        return dot < 0 ? rest : rest.substring(0, dot);
    }

    @Test
    void entitiesDeclareTheirModuleSchema() {
        ArchCondition<JavaClass> ownSchema = new ArchCondition<>("declare @Table(schema) of their module") {
            @Override
            public void check(JavaClass c, ConditionEvents events) {
                String expected = SCHEMAS.get(moduleOf(c));
                Table table = c.reflect().getAnnotation(Table.class);
                boolean ok = expected != null && table != null && expected.equals(table.schema());
                events.add(new SimpleConditionEvent(c, ok, c.getName() + " schema="
                        + (table == null ? "<none>" : table.schema()) + " expected=" + expected));
            }
        };
        classes().that().areAnnotatedWith(Entity.class).should(ownSchema).check(CLASSES);
    }

    @Test
    void entitiesAndRepositoriesStayInsideTheirModule() {
        for (String module : SCHEMAS.keySet()) {
            String pkg = ROOT + "." + module + "..";
            noClasses().that().resideOutsideOfPackage(pkg)
                    .should().dependOnClassesThat(
                            com.tngtech.archunit.base.DescribedPredicate.<JavaClass>describe(
                                    "entity or repository of " + module,
                                    c -> c.getPackageName().startsWith(ROOT + "." + module)
                                            && (c.isAnnotatedWith(Entity.class) || c.isAssignableTo(Repository.class))))
                    .because("tables of module " + module + " are private to it")
                    .check(CLASSES);
        }
    }

    @Test
    void nativeQueriesUseOnlyOwnSchema() {
        List<String> violations = new ArrayList<>();
        for (JavaClass c : CLASSES) {
            String module = moduleOf(c);
            if (!SCHEMAS.containsKey(module) || !c.isAssignableTo(Repository.class)) {
                continue;
            }
            for (Method m : c.reflect().getDeclaredMethods()) {
                Query q = m.getAnnotation(Query.class);
                if (q != null && q.nativeQuery()) {
                    foreignSchemas(module, q.value()).forEach(s -> violations.add(c.getSimpleName() + "." + m.getName() + " → " + s));
                }
            }
        }
        assertThat(violations).isEmpty();
    }

    @Test
    void migrationsUseOnlyOwnSchema() throws IOException {
        var resolver = new PathMatchingResourcePatternResolver();
        List<String> violations = new ArrayList<>();
        int files = 0;
        for (Map.Entry<String, String> e : SCHEMAS.entrySet()) {
            for (Resource r : resolver.getResources("classpath:db/migration/" + e.getValue() + "/*.sql")) {
                files++;
                String sql = r.getContentAsString(StandardCharsets.UTF_8);
                foreignSchemas(e.getKey(), sql).forEach(s -> violations.add(r.getFilename() + " (" + e.getValue() + ") → " + s));
            }
        }
        assertThat(files).as("migration files found").isGreaterThanOrEqualTo(SCHEMAS.size());
        assertThat(violations).isEmpty();
    }

    /** Các tham chiếu dạng {@code <schema>.} tới schema của module khác. */
    static List<String> foreignSchemas(String module, String sql) {
        String lower = sql.toLowerCase(Locale.ROOT);
        List<String> found = new ArrayList<>();
        SCHEMAS.forEach((other, schema) -> {
            if (!other.equals(module)
                    && Pattern.compile("(?<![a-z0-9_])\"?" + schema + "\"?\\s*\\.").matcher(lower).find()) {
                found.add(schema);
            }
        });
        return found;
    }

    @Test
    void detectorFindsCrossSchemaReferences() {
        assertThat(foreignSchemas("project", "select * from user_org.app_user")).containsExactly("user_org");
        assertThat(foreignSchemas("project", "select * from project.job")).isEmpty();
        assertThat(foreignSchemas("userorg", "select p.id from project p")).isEmpty();
    }
}
