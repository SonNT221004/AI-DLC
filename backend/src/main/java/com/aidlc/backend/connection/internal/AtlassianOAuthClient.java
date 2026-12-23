package com.aidlc.backend.connection.internal;

import com.aidlc.backend.platform.web.ApiException;
import com.aidlc.contracts.connection.ConnectionProvider;
import com.aidlc.contracts.connection.ConnectionSecrets;
import com.fasterxml.jackson.databind.JsonNode;
import java.time.Clock;
import java.util.Map;
import org.springframework.http.MediaType;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.util.UriComponentsBuilder;

/** Atlassian OAuth 2.0 (3LO): một token dùng cho cả Confluence và Jira của site được cấp quyền. */
class AtlassianOAuthClient implements OAuthProviderClient {

    private final ConnectionProperties.Atlassian props;
    private final RestClient http;
    private final Clock clock;

    AtlassianOAuthClient(ConnectionProperties.Atlassian props, RestClient.Builder http, Clock clock) {
        if (props.clientId() == null || props.clientSecret() == null) {
            throw new IllegalStateException("aidlc.connections.atlassian.client-id/client-secret are required in real mode");
        }
        this.props = props;
        this.http = http.build();
        this.clock = clock;
    }

    @Override
    public ConnectionProvider provider() {
        return ConnectionProvider.ATLASSIAN;
    }

    @Override
    public String mode() {
        return "real";
    }

    @Override
    public String authorizationUrl(String state, String redirectUri) {
        return UriComponentsBuilder.fromUriString(props.authBaseUrl() + "/authorize")
                .queryParam("audience", "api.atlassian.com")
                .queryParam("client_id", props.clientId())
                .queryParam("scope", props.scopes())
                .queryParam("redirect_uri", redirectUri)
                .queryParam("state", state)
                .queryParam("response_type", "code")
                .queryParam("prompt", "consent")
                .encode()
                .toUriString();
    }

    @Override
    public OAuthGrant exchange(String code, String redirectUri) {
        try {
            JsonNode token = http.post()
                    .uri(props.authBaseUrl() + "/oauth/token")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(Map.of(
                            "grant_type", "authorization_code",
                            "client_id", props.clientId(),
                            "client_secret", props.clientSecret(),
                            "code", code,
                            "redirect_uri", redirectUri))
                    .retrieve()
                    .body(JsonNode.class);
            String accessToken = token.path("access_token").asText(null);
            JsonNode resources = http.get()
                    .uri(props.apiBaseUrl() + "/oauth/token/accessible-resources")
                    .header("Authorization", "Bearer " + accessToken)
                    .accept(MediaType.APPLICATION_JSON)
                    .retrieve()
                    .body(JsonNode.class);
            if (resources == null || !resources.isArray() || resources.isEmpty()) {
                throw ApiException.badGateway("Atlassian token grants access to no site");
            }
            JsonNode site = resources.get(0);
            return new OAuthGrant(
                    accessToken,
                    token.path("refresh_token").asText(null),
                    clock.instant().plusSeconds(token.path("expires_in").asLong(3600)),
                    token.path("scope").asText(null),
                    site.path("name").asText(null),
                    site.path("url").asText(null),
                    Map.of(ConnectionSecrets.CLOUD_ID, site.path("id").asText()));
        } catch (RestClientException e) {
            throw ApiException.badGateway("Atlassian token exchange failed: " + e.getMessage());
        }
    }
}
