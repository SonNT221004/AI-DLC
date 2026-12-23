package com.aidlc.backend.connection.internal;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.aidlc.backend.platform.web.ApiException;
import com.aidlc.contracts.connection.ConnectionSecrets;
import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.springframework.web.client.RestClient;

/** OAuth client thật, gọi vào WireMock thay cho Atlassian / GitHub. */
class OAuthClientsWireMockTest {

    @RegisterExtension
    static WireMockExtension wm = WireMockExtension.newInstance().options(wireMockConfig().dynamicPort().http2PlainDisabled(true)).build();

    static final Clock CLOCK = Clock.fixed(Instant.parse("2026-01-01T00:00:00Z"), ZoneOffset.UTC);
    static final String REDIRECT = "http://localhost:8080/api/connections/oauth/callback";

    AtlassianOAuthClient atlassian() {
        return new AtlassianOAuthClient(new ConnectionProperties.Atlassian("cid", "secret", "read:jira-work offline_access",
                wm.baseUrl(), wm.baseUrl()), RestClient.builder(), CLOCK);
    }

    GitHubAppOAuthClient github() {
        return new GitHubAppOAuthClient(new ConnectionProperties.GitHub("gh-cid", "gh-secret", wm.baseUrl(), wm.baseUrl() + "/api"),
                RestClient.builder(), CLOCK);
    }

    @Test
    void atlassianAuthorizationUrlCarriesStateAndRedirect() {
        String url = atlassian().authorizationUrl("st-1", REDIRECT);
        assertThat(url).startsWith(wm.baseUrl() + "/authorize?")
                .contains("client_id=cid", "state=st-1", "response_type=code", "audience=api.atlassian.com",
                        "redirect_uri=http://localhost:8080/api/connections/oauth/callback");
    }

    @Test
    void atlassianExchangeReadsTokenAndSite() {
        wm.stubFor(post("/oauth/token")
                .withRequestBody(equalToJson("{\"grant_type\":\"authorization_code\",\"client_id\":\"cid\","
                        + "\"client_secret\":\"secret\",\"code\":\"c-1\",\"redirect_uri\":\"" + REDIRECT + "\"}"))
                .willReturn(okJson("{\"access_token\":\"at\",\"refresh_token\":\"rt\",\"expires_in\":3600,\"scope\":\"read:jira-work\"}")));
        wm.stubFor(get("/oauth/token/accessible-resources").withHeader("Authorization", equalTo("Bearer at"))
                .willReturn(okJson("[{\"id\":\"cloud-1\",\"name\":\"acme\",\"url\":\"https://acme.atlassian.net\"}]")));

        OAuthGrant g = atlassian().exchange("c-1", REDIRECT);
        assertThat(g.accessToken()).isEqualTo("at");
        assertThat(g.refreshToken()).isEqualTo("rt");
        assertThat(g.expiresAt()).isEqualTo(Instant.parse("2026-01-01T01:00:00Z"));
        assertThat(g.siteUrl()).isEqualTo("https://acme.atlassian.net");
        assertThat(g.extra()).containsEntry(ConnectionSecrets.CLOUD_ID, "cloud-1");
    }

    @Test
    void atlassianWithoutSitesIsBadGateway() {
        wm.stubFor(post("/oauth/token").willReturn(okJson("{\"access_token\":\"at\"}")));
        wm.stubFor(get("/oauth/token/accessible-resources").willReturn(okJson("[]")));
        assertThatThrownBy(() -> atlassian().exchange("c", REDIRECT)).isInstanceOf(ApiException.class)
                .hasMessageContaining("no site");
    }

    @Test
    void atlassianHttpErrorIsBadGateway() {
        wm.stubFor(post("/oauth/token").willReturn(aResponse().withStatus(401).withBody("{\"error\":\"invalid_grant\"}")));
        assertThatThrownBy(() -> atlassian().exchange("c", REDIRECT)).isInstanceOf(ApiException.class)
                .hasMessageContaining("Atlassian token exchange failed");
    }

    @Test
    void githubExchangeReadsTokenAndLogin() {
        wm.stubFor(post("/login/oauth/access_token")
                .willReturn(okJson("{\"access_token\":\"ghu_x\",\"refresh_token\":\"ghr_x\",\"expires_in\":28800,\"scope\":\"\"}")));
        wm.stubFor(get("/api/user").withHeader("Authorization", equalTo("Bearer ghu_x"))
                .willReturn(okJson("{\"login\":\"octocat\"}")));

        OAuthGrant g = github().exchange("c-2", REDIRECT);
        assertThat(g.accessToken()).isEqualTo("ghu_x");
        assertThat(g.externalAccount()).isEqualTo("octocat");
        assertThat(g.expiresAt()).isEqualTo(Instant.parse("2026-01-01T08:00:00Z"));
    }

    @Test
    void githubErrorBodyIsBadGateway() {
        // GitHub trả 200 kèm error khi code sai.
        wm.stubFor(post("/login/oauth/access_token")
                .willReturn(okJson("{\"error\":\"bad_verification_code\",\"error_description\":\"The code is incorrect\"}")));
        assertThatThrownBy(() -> github().exchange("c", REDIRECT)).isInstanceOf(ApiException.class)
                .hasMessageContaining("The code is incorrect");
    }

    @Test
    void realClientsRequireCredentials() {
        assertThatThrownBy(() -> new GitHubAppOAuthClient(new ConnectionProperties.GitHub(null, null, null, null),
                RestClient.builder(), CLOCK)).isInstanceOf(IllegalStateException.class);
    }
}
