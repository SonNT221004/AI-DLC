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
                null, "aidlc", "aidlc-secret", "test-bucket", null);
        var store = new S3ObjectStore(ObjectStoreAutoConfiguration.s3Client(cfg), cfg.bucket());
        store.ensureBucket();
        store.ensureBucket(); // lần hai không lỗi
        contract(store);
    }

    @Test
    void s3PresignedUrlDownloadsWithoutCredentialsAndRejectsTampering() throws Exception {
        String endpoint = "http://" + SEAWEED.getHost() + ":" + SEAWEED.getMappedPort(8333);
        var cfg = new ObjectStoreProperties.S3(endpoint, null, "aidlc", "aidlc-secret", "presign-bucket", null);
        var store = new S3ObjectStore(ObjectStoreAutoConfiguration.s3Client(cfg), cfg.bucket(),
                ObjectStoreAutoConfiguration.presigner(cfg));
        store.ensureBucket();
        store.put("jobs/j1/v1/aidlc-docs/inception/requirements.md", utf8("# Yêu cầu"), "text/markdown");

        java.net.URI url = store.presignGet("jobs/j1/v1/aidlc-docs/inception/requirements.md", Duration.ofMinutes(5),
                "requirements v1.md").orElseThrow();
        assertThat(url.toString()).startsWith(endpoint + "/presign-bucket/").contains("X-Amz-Signature=");

        var http = java.net.http.HttpClient.newHttpClient();
        var ok = http.send(java.net.http.HttpRequest.newBuilder(url).build(),
                java.net.http.HttpResponse.BodyHandlers.ofByteArray());
        assertThat(ok.statusCode()).isEqualTo(200);
        assertThat(new String(ok.body(), StandardCharsets.UTF_8)).isEqualTo("# Yêu cầu");
        assertThat(ok.headers().firstValue("Content-Disposition")).hasValueSatisfying(
                v -> assertThat(v).contains("attachment").contains("requirements_v1.md"));

        // Đổi key trong URL đã ký → chữ ký không khớp.
        var tampered = java.net.URI.create(url.toString().replace("requirements.md", "stories.md"));
        var denied = http.send(java.net.http.HttpRequest.newBuilder(tampered).build(),
                java.net.http.HttpResponse.BodyHandlers.discarding());
        assertThat(denied.statusCode()).isEqualTo(403);
    }

    @Test
    void storesWithoutPresignReturnEmpty() {
        assertThat(new InMemoryObjectStore().presignGet("a/b.md", Duration.ofMinutes(1), null)).isEmpty();
        assertThat(new FileSystemObjectStore(dir).presignGet("a/b.md", Duration.ofMinutes(1), null)).isEmpty();
        assertThatThrownBy(() -> new InMemoryObjectStore().presignGet("../x", Duration.ofMinutes(1), null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(S3ObjectStore.contentDisposition("tài liệu.md"))
                .isEqualTo("attachment; filename=\"t_i_li_u.md\"; filename*=UTF-8''t%C3%A0i%20li%E1%BB%87u.md");
    }
}
