package com.aidlc.shared.secrets;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * {@code aidlc.secrets.*}.
 *
 * @param backend  {@code vault} | {@code local} | {@code memory}
 * @param vault    cấu hình Vault (khi backend = vault)
 * @param local    cấu hình file mã hóa (khi backend = local)
 */
@ConfigurationProperties("aidlc.secrets")
public record SecretStoreProperties(String backend, Vault vault, Local local) {

    public SecretStoreProperties {
        backend = backend == null || backend.isBlank() ? "local" : backend;
        vault = vault == null ? new Vault(null, null, null, null) : vault;
        local = local == null ? new Local(null, null) : local;
    }

    /**
     * @param uri    ví dụ {@code http://localhost:8200}
     * @param token  token truy cập (dev: root token)
     * @param mount  mount KV v2, mặc định {@code secret}
     * @param prefix tiền tố path, mặc định {@code aidlc}
     */
    public record Vault(String uri, String token, String mount, String prefix) {
        public Vault {
            uri = uri == null || uri.isBlank() ? "http://localhost:8200" : uri;
            mount = mount == null || mount.isBlank() ? "secret" : mount;
            prefix = prefix == null ? "aidlc" : prefix;
        }
    }

    /**
     * @param directory thư mục chứa file, mặc định {@code ./.secrets}
     * @param key       khóa AES 32 byte, base64. Bắt buộc khi backend = local.
     */
    public record Local(String directory, String key) {
        public Local {
            directory = directory == null || directory.isBlank() ? ".secrets" : directory;
        }
    }
}
