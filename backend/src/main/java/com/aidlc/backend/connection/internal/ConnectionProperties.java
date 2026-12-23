package com.aidlc.backend.connection.internal;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * {@code aidlc.connections.*}.
 *
 * @param mode           {@code fake} (mặc định, chạy local không cần tài khoản thật) hoặc {@code real}
 * @param publicBaseUrl  URL công khai của hệ thống (gateway) để dựng redirect URI OAuth
 * @param stateTtl       thời hạn state OAuth
 * @param atlassian      OAuth 2.0 (3LO) app trên developer.atlassian.com
 * @param github         GitHub App (web application flow, user access token)
 */
@ConfigurationProperties("aidlc.connections")
record ConnectionProperties(
        String mode,
        String publicBaseUrl,
        Duration stateTtl,
        Atlassian atlassian,
        GitHub github) {

    static final String CALLBACK_PATH = "/api/connections/oauth/callback";

    ConnectionProperties {
        mode = mode == null || mode.isBlank() ? "fake" : mode;
        publicBaseUrl = publicBaseUrl == null || publicBaseUrl.isBlank() ? "http://localhost:8080" : stripSlash(publicBaseUrl);
        stateTtl = stateTtl == null ? Duration.ofMinutes(10) : stateTtl;
        atlassian = atlassian == null ? new Atlassian(null, null, null, null, null) : atlassian;
        github = github == null ? new GitHub(null, null, null, null) : github;
    }

    String callbackUrl() {
        return publicBaseUrl + CALLBACK_PATH;
    }

    boolean fake() {
        return "fake".equals(mode);
    }

    private static String stripSlash(String s) {
        return s.endsWith("/") ? s.substring(0, s.length() - 1) : s;
    }

    /**
     * @param scopes  quyền tối thiểu: đọc/ghi trang Confluence, đọc/ghi issue Jira, refresh token
     */
    record Atlassian(String clientId, String clientSecret, String scopes, String authBaseUrl, String apiBaseUrl) {
        Atlassian {
            scopes = scopes == null || scopes.isBlank()
                    ? "read:confluence-content.all write:confluence-content read:confluence-space.summary "
                            + "read:jira-work write:jira-work offline_access"
                    : scopes;
            authBaseUrl = authBaseUrl == null || authBaseUrl.isBlank() ? "https://auth.atlassian.com" : stripSlash(authBaseUrl);
            apiBaseUrl = apiBaseUrl == null || apiBaseUrl.isBlank() ? "https://api.atlassian.com" : stripSlash(apiBaseUrl);
        }
    }

    /**
     * GitHub App: quyền đặt trong cấu hình app (Contents: read/write, Pull requests: read/write,
     * Metadata: read). Không có scope trong URL authorize.
     */
    record GitHub(String clientId, String clientSecret, String baseUrl, String apiBaseUrl) {
        GitHub {
            baseUrl = baseUrl == null || baseUrl.isBlank() ? "https://github.com" : stripSlash(baseUrl);
            apiBaseUrl = apiBaseUrl == null || apiBaseUrl.isBlank() ? "https://api.github.com" : stripSlash(apiBaseUrl);
        }
    }
}
