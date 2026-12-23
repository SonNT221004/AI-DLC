package com.aidlc.integrations;

import java.nio.file.Path;
import java.time.Duration;
import java.util.Locale;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * {@code aidlc.integrations.*}.
 *
 * @param mode      {@code fake} (mặc định: in-memory + git bare repo cục bộ) hoặc {@code real}
 * @param http      timeout HTTP
 * @param atlassian endpoint Atlassian và OAuth app (để refresh token)
 * @param github    endpoint GitHub và OAuth app (để refresh token)
 * @param fake      cấu hình chế độ fake
 */
@ConfigurationProperties("aidlc.integrations")
public record IntegrationsProperties(String mode, Http http, Atlassian atlassian, GitHub github, Fake fake) {

    public static final String FAKE = "fake";
    public static final String REAL = "real";

    public IntegrationsProperties {
        mode = mode == null || mode.isBlank() ? FAKE : mode.trim().toLowerCase(Locale.ROOT);
        if (!FAKE.equals(mode) && !REAL.equals(mode)) {
            throw new IllegalArgumentException("aidlc.integrations.mode must be fake or real: " + mode);
        }
        http = http == null ? new Http(null, null) : http;
        atlassian = atlassian == null ? new Atlassian(null, null, null, null) : atlassian;
        github = github == null ? new GitHub(null, null, null, null, null) : github;
        fake = fake == null ? new Fake(null, null, null, null, null) : fake;
    }

    public static IntegrationsProperties defaults() {
        return new IntegrationsProperties(null, null, null, null, null);
    }

    public boolean isFake() {
        return FAKE.equals(mode);
    }

    public record Http(Duration connectTimeout, Duration readTimeout) {
        public Http {
            connectTimeout = connectTimeout == null ? Duration.ofSeconds(10) : connectTimeout;
            readTimeout = readTimeout == null ? Duration.ofSeconds(60) : readTimeout;
        }
    }

    /**
     * @param apiBaseUrl  {@code https://api.atlassian.com} (Confluence/Jira qua {@code /ex/{product}/{cloudId}})
     * @param authBaseUrl {@code https://auth.atlassian.com} (refresh token)
     */
    public record Atlassian(String apiBaseUrl, String authBaseUrl, String clientId, String clientSecret) {
        public Atlassian {
            apiBaseUrl = trim(apiBaseUrl, "https://api.atlassian.com");
            authBaseUrl = trim(authBaseUrl, "https://auth.atlassian.com");
        }
    }

    /**
     * @param apiBaseUrl {@code https://api.github.com}
     * @param webBaseUrl {@code https://github.com} (refresh token)
     * @param gitBaseUrl {@code https://github.com} (clone/push {@code <base>/<owner>/<repo>.git})
     */
    public record GitHub(String apiBaseUrl, String webBaseUrl, String gitBaseUrl, String clientId, String clientSecret) {
        public GitHub {
            apiBaseUrl = trim(apiBaseUrl, "https://api.github.com");
            webBaseUrl = trim(webBaseUrl, "https://github.com");
            gitBaseUrl = trim(gitBaseUrl, webBaseUrl);
        }
    }

    /**
     * @param directory          nơi chứa git bare repo giả (mỗi org một thư mục)
     * @param atlassianSiteUrl   URL site giả trong link Confluence/Jira
     * @param githubWebUrl       URL GitHub giả trong link PR
     * @param webhookUrl         fake GitHub gửi webhook tới đây (backend {@code /api/webhooks/github});
     *                           trống → chỉ ghi lại trong bộ nhớ
     * @param webhookSecret      secret ký webhook, phải trùng {@code aidlc.github.webhook-secret} của backend
     */
    public record Fake(Path directory, String atlassianSiteUrl, String githubWebUrl, String webhookUrl, String webhookSecret) {
        public Fake {
            directory = directory == null ? Path.of(System.getProperty("java.io.tmpdir"), "aidlc-fake-github") : directory;
            atlassianSiteUrl = trim(atlassianSiteUrl, "https://fake-site.atlassian.local");
            githubWebUrl = trim(githubWebUrl, "https://github.local");
            webhookUrl = webhookUrl == null || webhookUrl.isBlank() ? null : webhookUrl.trim();
            webhookSecret = webhookSecret == null || webhookSecret.isBlank() ? null : webhookSecret;
        }
    }

    private static String trim(String url, String fallback) {
        String v = url == null || url.isBlank() ? fallback : url.trim();
        return v.endsWith("/") ? v.substring(0, v.length() - 1) : v;
    }
}
