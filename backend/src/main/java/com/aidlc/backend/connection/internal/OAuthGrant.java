package com.aidlc.backend.connection.internal;

import java.time.Instant;
import java.util.Map;

/**
 * Kết quả đổi authorization code lấy token.
 *
 * @param expiresAt       null = token không hết hạn
 * @param externalAccount tài khoản / site bên ngoài để hiển thị
 * @param siteUrl         URL site
 * @param extra           dữ liệu thêm cần lưu cùng token (ví dụ cloud_id)
 */
record OAuthGrant(
        String accessToken,
        String refreshToken,
        Instant expiresAt,
        String scope,
        String externalAccount,
        String siteUrl,
        Map<String, String> extra) {

    OAuthGrant {
        if (accessToken == null || accessToken.isBlank()) {
            throw new IllegalArgumentException("provider returned no access token");
        }
        extra = extra == null ? Map.of() : Map.copyOf(extra);
    }
}
