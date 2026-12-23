package com.aidlc.backend.platform.security;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * {@code aidlc.jwt.*}. Khóa RSA dạng PEM (PKCS#8 cho private key, X.509 SubjectPublicKeyInfo cho public key).
 * Không cấu hình khóa → backend tự sinh cặp khóa tạm khi khởi động (chỉ hợp với một instance ở local).
 *
 * @param privateKey PEM private key
 * @param publicKey  PEM public key
 * @param keyId      {@code kid} trong header JWT và JWKS
 * @param ttl        thời hạn token
 */
@ConfigurationProperties("aidlc.jwt")
public record JwtProperties(String privateKey, String publicKey, String keyId, Duration ttl) {

    public JwtProperties {
        keyId = keyId == null || keyId.isBlank() ? "aidlc-1" : keyId;
        ttl = ttl == null ? Duration.ofHours(8) : ttl;
    }
}
