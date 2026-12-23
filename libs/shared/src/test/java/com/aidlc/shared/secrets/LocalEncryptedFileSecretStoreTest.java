package com.aidlc.shared.secrets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class LocalEncryptedFileSecretStoreTest {

    @TempDir
    Path dir;

    private static String newKey() {
        byte[] k = new byte[32];
        new SecureRandom().nextBytes(k);
        return Base64.getEncoder().encodeToString(k);
    }

    @Test
    void roundTripsAndEncryptsAtRest() throws Exception {
        var store = new LocalEncryptedFileSecretStore(dir, newKey());
        store.put("orgs/o1/connections/github", Map.of("access_token", "gho_supersecret"));

        assertThat(store.get("orgs/o1/connections/github")).contains(Map.of("access_token", "gho_supersecret"));
        Path file = dir.resolve("orgs/o1/connections/github.secret");
        assertThat(Files.readString(file)).doesNotContain("supersecret").doesNotContain("access_token");
    }

    @Test
    void overwritesAndDeletes() {
        var store = new LocalEncryptedFileSecretStore(dir, newKey());
        store.put("a/b", Map.of("k", "1"));
        store.put("a/b", Map.of("k", "2"));
        assertThat(store.get("a/b")).contains(Map.of("k", "2"));
        store.delete("a/b");
        store.delete("a/b");
        assertThat(store.get("a/b")).isEmpty();
    }

    @Test
    void wrongKeyCannotDecrypt() {
        new LocalEncryptedFileSecretStore(dir, newKey()).put("x", Map.of("k", "v"));
        var other = new LocalEncryptedFileSecretStore(dir, newKey());
        assertThatThrownBy(() -> other.get("x")).hasMessageContaining("cannot decrypt");
    }

    @Test
    void fileMovedToAnotherPathCannotBeDecrypted() throws Exception {
        var store = new LocalEncryptedFileSecretStore(dir, newKey());
        store.put("orgs/o1/token", Map.of("k", "v"));
        Files.createDirectories(dir.resolve("orgs/o2"));
        Files.copy(dir.resolve("orgs/o1/token.secret"), dir.resolve("orgs/o2/token.secret"));
        assertThatThrownBy(() -> store.get("orgs/o2/token")).hasMessageContaining("cannot decrypt");
    }

    @Test
    void rejectsPathTraversalAndBadKeys() {
        var store = new LocalEncryptedFileSecretStore(dir, newKey());
        assertThatThrownBy(() -> store.put("../evil", Map.of())).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> store.get("/abs")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> store.get("a//b")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new LocalEncryptedFileSecretStore(dir, Base64.getEncoder().encodeToString(new byte[16])))
                .hasMessageContaining("32 bytes");
    }
}
