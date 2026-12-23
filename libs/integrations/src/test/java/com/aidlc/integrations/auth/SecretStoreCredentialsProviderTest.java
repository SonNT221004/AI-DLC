package com.aidlc.integrations.auth;

import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.matchingJsonPath;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.stubFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.verify;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.aidlc.contracts.connection.ConnectionProvider;
import com.aidlc.contracts.connection.ConnectionSecrets;
import com.aidlc.integrations.IntegrationException;
import com.aidlc.integrations.IntegrationException.Kind;
import com.aidlc.integrations.IntegrationsProperties;
import com.aidlc.integrations.WireMockSupport;
import com.aidlc.shared.secrets.InMemorySecretStore;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;

class SecretStoreCredentialsProviderTest extends WireMockSupport {

    static final Instant NOW = Instant.parse("2026-12-23T10:00:00Z");
    static final String ORG = "11111111-1111-1111-1111-111111111111";
    final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
    final InMemorySecretStore store = new InMemorySecretStore();

    SecretStoreCredentialsProvider provider(boolean withClientCredentials) {
        String id = withClientCredentials ? "cid" : null;
        String secret = withClientCredentials ? "csecret" : null;
        var props = new IntegrationsProperties("real", null,
                new IntegrationsProperties.Atlassian(baseUrl(), baseUrl(), id, secret),
                new IntegrationsProperties.GitHub(baseUrl(), baseUrl(), null, id, secret), null);
        return new SecretStoreCredentialsProvider(store, new OAuthTokenRefresher(props, http, clock), clock);
    }

    void save(ConnectionProvider p, Instant expiresAt) {
        Map<String, String> s = new HashMap<>();
        s.put(ConnectionSecrets.ACCESS_TOKEN, "old-access");
        s.put(ConnectionSecrets.REFRESH_TOKEN, "old-refresh");
        s.put(ConnectionSecrets.SITE_URL, "https://acme.atlassian.net");
        s.put(ConnectionSecrets.CLOUD_ID, "cloud-1");
        s.put(ConnectionSecrets.MODE, "real");
        if (expiresAt != null) {
            s.put(ConnectionSecrets.EXPIRES_AT, expiresAt.toString());
        }
        store.put(ConnectionSecrets.path(ORG, p), s);
    }

    @Test
    void missingConnectionIsNotConnected() {
        assertThatThrownBy(() -> provider(true).get(ORG, ConnectionProvider.GITHUB))
                .isInstanceOfSatisfying(IntegrationException.class, e -> {
                    assertThat(e.kind()).isEqualTo(Kind.NOT_CONNECTED);
                    assertThat(e.retryable()).isFalse();
                });
    }

    @Test
    void validTokenIsReturnedWithoutRefresh() {
        save(ConnectionProvider.ATLASSIAN, NOW.plusSeconds(3600));
        Credentials c = provider(true).get(ORG, ConnectionProvider.ATLASSIAN);
        assertThat(c.accessToken()).isEqualTo("old-access");
        assertThat(c.cloudId()).isEqualTo("cloud-1");
        assertThat(c.toString()).doesNotContain("old-access");
        verify(0, postRequestedFor(urlPathEqualTo("/oauth/token")));
    }

    @Test
    void expiringAtlassianTokenIsRefreshedAndRotatedTokenSaved() {
        save(ConnectionProvider.ATLASSIAN, NOW.plusSeconds(30));
        stubFor(post(urlPathEqualTo("/oauth/token")).willReturn(okJson(
                "{\"access_token\": \"new-access\", \"refresh_token\": \"new-refresh\", \"expires_in\": 3600}")));

        Credentials c = provider(true).get(ORG, ConnectionProvider.ATLASSIAN);

        assertThat(c.accessToken()).isEqualTo("new-access");
        assertThat(c.expiresAt()).isEqualTo(NOW.plusSeconds(3600));
        Map<String, String> saved = store.get(ConnectionSecrets.path(ORG, ConnectionProvider.ATLASSIAN)).orElseThrow();
        assertThat(saved).containsEntry(ConnectionSecrets.REFRESH_TOKEN, "new-refresh")
                .containsEntry(ConnectionSecrets.CLOUD_ID, "cloud-1");
        verify(postRequestedFor(urlPathEqualTo("/oauth/token"))
                .withRequestBody(matchingJsonPath("$.grant_type", equalTo("refresh_token")))
                .withRequestBody(matchingJsonPath("$.refresh_token", equalTo("old-refresh")))
                .withRequestBody(matchingJsonPath("$.client_id", equalTo("cid"))));
    }

    @Test
    void githubRefreshErrorIn200BodyMeansReconnect() {
        save(ConnectionProvider.GITHUB, NOW.minusSeconds(1));
        stubFor(post(urlPathEqualTo("/login/oauth/access_token")).willReturn(okJson("{\"error\": \"bad_refresh_token\"}")));
        assertThatThrownBy(() -> provider(true).get(ORG, ConnectionProvider.GITHUB))
                .isInstanceOfSatisfying(IntegrationException.class, e -> {
                    assertThat(e.kind()).isEqualTo(Kind.UNAUTHORIZED);
                    assertThat(e.getMessage()).contains("bad_refresh_token", "reconnect");
                });
    }

    @Test
    void expiredTokenWithoutClientCredentialsCannotRefresh() {
        save(ConnectionProvider.ATLASSIAN, NOW.minusSeconds(1));
        assertThatThrownBy(() -> provider(false).get(ORG, ConnectionProvider.ATLASSIAN))
                .isInstanceOfSatisfying(IntegrationException.class, e -> assertThat(e.kind()).isEqualTo(Kind.UNAUTHORIZED));
    }
}
