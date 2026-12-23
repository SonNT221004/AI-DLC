package com.aidlc.backend.connection.internal;

import com.aidlc.backend.platform.web.ApiException;
import com.aidlc.contracts.connection.ConnectionProvider;
import com.fasterxml.jackson.databind.JsonNode;
import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import org.springframework.http.MediaType;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.util.UriComponentsBuilder;

/**
 * GitHub App, web application flow (user access token). Quyền do cấu hình app quyết định và chỉ
 * áp dụng trên repo đã cài app. Hệ thống không bao giờ gọi API merge (xem decisions.md).
 */
class GitHubAppOAuthClient implements OAuthProviderClient {

    private final ConnectionProperties.GitHub props;
    private final RestClient http;
    private final Clock clock;

    GitHubAppOAuthClient(ConnectionProperties.GitHub props, RestClient.Builder http, Clock clock) {
        if (props.clientId() == null || props.clientSecret() == null) {
            throw new IllegalStateException("aidlc.connections.github.client-id/client-secret are required in real mode");
        }
        this.props = props;
        this.http = http.build();
        this.clock = clock;
    }

    @Override
    public ConnectionProvider provider() {
        return ConnectionProvider.GITHUB;
    }

    @Override
    public String mode() {
        return "real";
    }

    @Override
    public String authorizationUrl(String state, String redirectUri) {
        return UriComponentsBuilder.fromUriString(props.baseUrl() + "/login/oauth/authorize")
                .queryParam("client_id", props.clientId())
                .queryParam("redirect_uri", redirectUri)
                .queryParam("state", state)
                .encode()
                .toUriString();
    }

    @Override
    public OAuthGrant exchange(String code, String redirectUri) {
        try {
            JsonNode token = http.post()
                    .uri(props.baseUrl() + "/login/oauth/access_token")
                    .contentType(MediaType.APPLICATION_JSON)
                    .accept(MediaType.APPLICATION_JSON)
                    .body(Map.of(
                            "client_id", props.clientId(),
                            "client_secret", props.clientSecret(),
                            "code", code,
                            "redirect_uri", redirectUri))
                    .retrieve()
                    .body(JsonNode.class);
            if (token == null || token.hasNonNull("error")) {
                throw ApiException.badGateway("GitHub token exchange failed: "
                        + (token == null ? "empty response" : token.path("error_description").asText(token.path("error").asText())));
            }
            String accessToken = token.path("access_token").asText(null);
            JsonNode user = http.get()
                    .uri(props.apiBaseUrl() + "/user")
                    .header("Authorization", "Bearer " + accessToken)
                    .accept(MediaType.valueOf("application/vnd.github+json"))
                    .retrieve()
                    .body(JsonNode.class);
            Instant expiresAt = token.hasNonNull("expires_in")
                    ? clock.instant().plusSeconds(token.get("expires_in").asLong())
                    : null;
            return new OAuthGrant(
                    accessToken,
                    token.path("refresh_token").asText(null),
                    expiresAt,
                    token.path("scope").asText(""),
                    user == null ? null : user.path("login").asText(null),
                    props.baseUrl(),
                    Map.of());
        } catch (RestClientException e) {
            throw ApiException.badGateway("GitHub token exchange failed: " + e.getMessage());
        }
    }
}
