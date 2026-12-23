package com.aidlc.integrations.auth;

import com.aidlc.contracts.connection.ConnectionProvider;
import com.aidlc.contracts.connection.ConnectionSecrets;
import com.aidlc.integrations.IntegrationException;
import com.aidlc.integrations.IntegrationException.Kind;
import com.aidlc.integrations.IntegrationsProperties;
import com.aidlc.integrations.http.HttpSupport;
import com.fasterxml.jackson.databind.JsonNode;
import java.time.Clock;
import java.util.HashMap;
import java.util.Map;
import org.springframework.http.MediaType;

/**
 * Đổi refresh token lấy access token mới (Atlassian 3LO xoay vòng refresh token; GitHub App user
 * token hết hạn sau 8 giờ). Cần client id/secret của OAuth app trong cấu hình worker.
 */
public class OAuthTokenRefresher {

    private final IntegrationsProperties props;
    private final HttpSupport http;
    private final Clock clock;

    public OAuthTokenRefresher(IntegrationsProperties props, HttpSupport http, Clock clock) {
        this.props = props;
        this.http = http;
        this.clock = clock;
    }

    /** Trả bản secret mới (giữ các trường khác); lỗi → UNAUTHORIZED (cần kết nối lại) hoặc UNAVAILABLE. */
    public Map<String, String> refresh(ConnectionProvider provider, Map<String, String> secret) {
        String refreshToken = secret.get(ConnectionSecrets.REFRESH_TOKEN);
        String system = system(provider);
        if (refreshToken == null || refreshToken.isBlank()) {
            throw new IntegrationException(system, Kind.UNAUTHORIZED, "access token expired and no refresh token; reconnect");
        }
        String clientId;
        String clientSecret;
        String url;
        switch (provider) {
            case ATLASSIAN -> {
                clientId = props.atlassian().clientId();
                clientSecret = props.atlassian().clientSecret();
                url = props.atlassian().authBaseUrl() + "/oauth/token";
            }
            case GITHUB -> {
                clientId = props.github().clientId();
                clientSecret = props.github().clientSecret();
                url = props.github().webBaseUrl() + "/login/oauth/access_token";
            }
            default -> throw new IllegalArgumentException(provider.name());
        }
        if (clientId == null || clientId.isBlank() || clientSecret == null || clientSecret.isBlank()) {
            throw new IntegrationException(system, Kind.UNAUTHORIZED,
                    "access token expired; set aidlc.integrations." + system + ".client-id/client-secret to refresh");
        }
        JsonNode token;
        try {
            token = HttpSupport.call(system, "refresh token", () -> http.client(url, null).post()
                    .contentType(MediaType.APPLICATION_JSON)
                    .accept(MediaType.APPLICATION_JSON)
                    .body(Map.of(
                            "grant_type", "refresh_token",
                            "client_id", clientId,
                            "client_secret", clientSecret,
                            "refresh_token", refreshToken))
                    .retrieve()
                    .body(JsonNode.class));
        } catch (IntegrationException e) {
            if (e.retryable()) {
                throw e;
            }
            throw new IntegrationException(system, Kind.UNAUTHORIZED, e.status(), "refresh rejected; reconnect", e);
        }
        // GitHub trả lỗi với HTTP 200 + trường error.
        if (token == null || token.hasNonNull("error") || !token.hasNonNull("access_token")) {
            String why = token == null ? "empty response" : token.path("error").asText("no access_token");
            throw new IntegrationException(system, Kind.UNAUTHORIZED, "refresh rejected (" + why + "); reconnect");
        }
        Map<String, String> updated = new HashMap<>(secret);
        updated.put(ConnectionSecrets.ACCESS_TOKEN, token.get("access_token").asText());
        if (token.hasNonNull("refresh_token")) {
            updated.put(ConnectionSecrets.REFRESH_TOKEN, token.get("refresh_token").asText());
        }
        if (token.hasNonNull("expires_in")) {
            updated.put(ConnectionSecrets.EXPIRES_AT, clock.instant().plusSeconds(token.get("expires_in").asLong()).toString());
        } else {
            updated.remove(ConnectionSecrets.EXPIRES_AT);
        }
        if (token.hasNonNull("scope")) {
            updated.put(ConnectionSecrets.SCOPE, token.get("scope").asText());
        }
        return updated;
    }

    static String system(ConnectionProvider provider) {
        return provider == ConnectionProvider.ATLASSIAN ? "atlassian" : "github";
    }
}
