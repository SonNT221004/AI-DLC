package com.aidlc.contracts.connection;

import java.util.Locale;
import java.util.Objects;

/**
 * Quy ước lưu token kết nối trong SecretStore, dùng chung giữa backend (ghi khi OAuth xong)
 * và worker (đọc khi gọi Confluence / Jira / GitHub). DB chỉ giữ path làm tham chiếu.
 */
public final class ConnectionSecrets {

    private ConnectionSecrets() {
    }

    public static final String ACCESS_TOKEN = "access_token";
    public static final String REFRESH_TOKEN = "refresh_token";
    /** ISO-8601; vắng mặt = token không hết hạn. */
    public static final String EXPIRES_AT = "expires_at";
    public static final String SCOPE = "scope";
    /** Tài khoản bên ngoài (Atlassian site name / GitHub login). */
    public static final String ACCOUNT = "account";
    /** URL site (Atlassian: https://x.atlassian.net; GitHub: https://github.com). */
    public static final String SITE_URL = "site_url";
    /** Atlassian cloud id, dùng cho https://api.atlassian.com/ex/{confluence|jira}/{cloudId}. */
    public static final String CLOUD_ID = "cloud_id";
    /** {@code fake} | {@code real}: worker chọn client tương ứng. */
    public static final String MODE = "mode";

    /** {@code orgs/<orgId>/connections/<provider>}. */
    public static String path(String orgId, ConnectionProvider provider) {
        Objects.requireNonNull(orgId, "orgId");
        Objects.requireNonNull(provider, "provider");
        return "orgs/" + orgId + "/connections/" + provider.name().toLowerCase(Locale.ROOT);
    }
}
