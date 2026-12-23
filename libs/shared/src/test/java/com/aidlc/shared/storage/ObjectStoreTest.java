package com.aidlc.shared.storage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.MountableFile;

@Testcontainers
class ObjectStoreTest {

    /** Cùng image và cấu hình S3 như docker-compose. */
    @Container
    static final GenericContainer<?> SEAWEED = new GenericContainer<>("chrislusf/seaweedfs:3.80")
            .withCommand("server", "-dir=/data", "-s3", "-s3.port=8333", "-s3.config=/etc/seaweedfs/s3.json")
            .withCopyFileToContainer(MountableFile.forHostPath(Path.of("../../infra/seaweedfs/s3.json")), "/etc/seaweedfs/s3.json")
            .withExposedPorts(8333)
            .waitingFor(Wait.forListeningPorts(8333).withStartupTimeout(Duration.ofMinutes(2)));

    @TempDir
    Path dir;

    static byte[] utf8(String s) {
        return s.getBytes(StandardCharsets.UTF_8);
    }

    void contract(ObjectStore store) {
        store.put("jobs/j1/v1/inception/requirements.md", utf8("# Yêu cầu"), "text/markdown");
        store.put("jobs/j1/v1/inception/stories.md", utf8("a"), "text/markdown");
        store.put("jobs/j2/v1/x.md", utf8("b"), "text/markdown");

        assertThat(store.get("jobs/j1/v1/inception/requirements.md")).hasValueSatisfying(
                b -> assertThat(new String(b, StandardCharsets.UTF_8)).isEqualTo("# Yêu cầu"));
        assertThat(store.get("jobs/j1/v1/missing.md")).isEmpty();
        assertThat(store.list("jobs/j1/")).containsExactly(
                "jobs/j1/v1/inception/requirements.md", "jobs/j1/v1/inception/stories.md");

        store.put("jobs/j1/v1/inception/stories.md", utf8("c"), "text/markdown");
        assertThat(store.get("jobs/j1/v1/inception/stories.md")).hasValueSatisfying(b -> assertThat(b).isEqualTo(utf8("c")));

        for (String bad : List.of("/abs", "a/../b", "a//b", "a\\b", "")) {
            assertThatThrownBy(() -> store.put(bad, utf8("x"), "text/plain")).isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test
    void inMemory() {
        contract(new InMemoryObjectStore());
    }

    @Test
    void fileSystem() {
        var store = new FileSystemObjectStore(dir);
        contract(store);
        assertThat(dir.resolve("jobs/j1/v1/inception/requirements.md")).exists();
    }

    @Test
    void s3OnSeaweedFs() {
        var cfg = new ObjectStoreProperties.S3("http://" + SEAWEED.getHost() + ":" + SEAWEED.getMappedPort(8333),
                null, "aidlc", "aidlc-secret", "test-bucket");
        var store = new S3ObjectStore(ObjectStoreAutoConfiguration.s3Client(cfg), cfg.bucket());
        store.ensureBucket();
        store.ensureBucket(); // lần hai không lỗi
        contract(store);
    }
}
