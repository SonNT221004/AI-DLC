package com.aidlc.shared.secrets;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.Base64;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class DevKeyTest {

    @TempDir
    Path dir;

    @Test
    void generatesKeyOnceAndReusesIt() {
        String first = SecretStoreAutoConfiguration.devKey(dir);
        assertThat(Base64.getDecoder().decode(first)).hasSize(32);
        assertThat(SecretStoreAutoConfiguration.devKey(dir)).isEqualTo(first);

        // Dữ liệu ghi bằng key sinh ra vẫn đọc được sau khi "khởi động lại".
        new LocalEncryptedFileSecretStore(dir, first).put("orgs/o/connections/github", Map.of("access_token", "t"));
        var reopened = new LocalEncryptedFileSecretStore(dir, SecretStoreAutoConfiguration.devKey(dir));
        assertThat(reopened.get("orgs/o/connections/github")).contains(Map.of("access_token", "t"));
    }
}
