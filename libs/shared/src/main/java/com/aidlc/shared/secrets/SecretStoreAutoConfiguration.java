package com.aidlc.shared.secrets;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.util.Base64;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.vault.authentication.TokenAuthentication;
import org.springframework.vault.client.VaultEndpoint;
import org.springframework.vault.core.VaultTemplate;

/** Tạo bean {@link SecretStore} theo {@code aidlc.secrets.backend}. */
@AutoConfiguration
@EnableConfigurationProperties(SecretStoreProperties.class)
public class SecretStoreAutoConfiguration {

    private static final Logger log = LoggerFactory.getLogger(SecretStoreAutoConfiguration.class);

    @Bean
    @ConditionalOnMissingBean(SecretStore.class)
    public SecretStore secretStore(SecretStoreProperties props) {
        return switch (props.backend()) {
            case "vault" -> {
                var v = props.vault();
                if (v.token() == null || v.token().isBlank()) {
                    throw new IllegalStateException("aidlc.secrets.vault.token is required when backend=vault");
                }
                var template = new VaultTemplate(VaultEndpoint.from(URI.create(v.uri())), new TokenAuthentication(v.token()));
                log.info("SecretStore: Vault {} mount={} prefix={}", v.uri(), v.mount(), v.prefix());
                yield new VaultSecretStore(template, v.mount(), v.prefix());
            }
            case "local" -> {
                var l = props.local();
                Path dir = Path.of(l.directory());
                String key = l.key() == null || l.key().isBlank() ? devKey(dir) : l.key();
                log.info("SecretStore: local encrypted files in {}", dir.toAbsolutePath());
                yield new LocalEncryptedFileSecretStore(dir, key);
            }
            case "memory" -> {
                log.warn("SecretStore: in-memory (test only, secrets are lost on restart)");
                yield new InMemorySecretStore();
            }
            default -> throw new IllegalStateException("unknown aidlc.secrets.backend: " + props.backend());
        };
    }

    /**
     * Không cấu hình key: đọc hoặc sinh {@code <directory>/.master-key}. Key nằm cạnh dữ liệu nên
     * chỉ dùng cho dev; môi trường thật dùng Vault hoặc truyền key qua biến môi trường.
     */
    static String devKey(Path dir) {
        Path file = dir.resolve(".master-key");
        try {
            if (Files.exists(file)) {
                return Files.readString(file, StandardCharsets.US_ASCII).trim();
            }
            byte[] raw = new byte[32];
            new SecureRandom().nextBytes(raw);
            String key = Base64.getEncoder().encodeToString(raw);
            Files.createDirectories(dir);
            Files.writeString(file, key, StandardCharsets.US_ASCII);
            log.warn("SecretStore: no aidlc.secrets.local.key; generated dev key at {} (DEV ONLY)", file.toAbsolutePath());
            return key;
        } catch (IOException e) {
            throw new UncheckedIOException("cannot create dev secret key " + file, e);
        }
    }
}
