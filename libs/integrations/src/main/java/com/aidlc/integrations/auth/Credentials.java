package com.aidlc.integrations.auth;

import com.aidlc.contracts.connection.ConnectionProvider;
import java.time.Instant;

/**
 * Token của org cho một provider, đọc từ SecretStore (do backend ghi khi OAuth xong).
 *
 * @param siteUrl   Atlassian: {@code https://x.atlassian.net}; GitHub: {@code https://github.com}
 * @param cloudId   Atlassian cloud id (null với GitHub)
 * @param mode      {@code fake} | {@code real}: chế độ của kết nối lúc được tạo
 * @param expiresAt null = không hết hạn
 */
public record Credentials(
        ConnectionProvider provider,
        String accessToken,
        String siteUrl,
        String cloudId,
        String account,
        String mode,
        Instant expiresAt) {

    /** Không in token ra log. */
    @Override
    public String toString() {
        return "Credentials[provider=" + provider + ", account=" + account + ", siteUrl=" + siteUrl
                + ", mode=" + mode + ", expiresAt=" + expiresAt + ", accessToken=***]";
    }
}
