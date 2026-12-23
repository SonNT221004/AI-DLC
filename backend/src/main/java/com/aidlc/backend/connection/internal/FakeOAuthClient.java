package com.aidlc.backend.connection.internal;

import com.aidlc.contracts.connection.ConnectionProvider;
import com.aidlc.contracts.connection.ConnectionSecrets;
import java.time.Clock;
import java.util.Locale;
import java.util.Map;
import org.springframework.web.util.UriComponentsBuilder;

/**
 * Provider giả để chạy local / test: "trang đồng ý" là endpoint của chính backend
 * ({@link FakeAuthorizeController}) chuyển hướng thẳng về callback kèm code.
 */
class FakeOAuthClient implements OAuthProviderClient {

    static final String CODE_PREFIX = "fake-code-";
    static final String AUTHORIZE_PATH = "/api/connections/oauth/fake/authorize";

    private final ConnectionProvider provider;
    private final String publicBaseUrl;
    private final Clock clock;

    FakeOAuthClient(ConnectionProvider provider, String publicBaseUrl, Clock clock) {
        this.provider = provider;
        this.publicBaseUrl = publicBaseUrl;
        this.clock = clock;
    }

    @Override
    public ConnectionProvider provider() {
        return provider;
    }

    @Override
    public String mode() {
        return "fake";
    }

    @Override
    public String authorizationUrl(String state, String redirectUri) {
        return UriComponentsBuilder.fromUriString(publicBaseUrl + AUTHORIZE_PATH)
                .queryParam("provider", provider.name())
                .queryParam("state", state)
                .queryParam("redirect_uri", redirectUri)
                .encode()
                .toUriString();
    }

    @Override
    public OAuthGrant exchange(String code, String redirectUri) {
        if (code == null || !code.startsWith(CODE_PREFIX)) {
            throw new IllegalArgumentException("invalid fake authorization code");
        }
        String p = provider.name().toLowerCase(Locale.ROOT);
        return switch (provider) {
            case ATLASSIAN -> new OAuthGrant("fake-atlassian-token", "fake-atlassian-refresh",
                    clock.instant().plusSeconds(3600), "read:confluence-content.all write:confluence-content "
                            + "read:jira-work write:jira-work offline_access",
                    "fake-site", "https://fake-site.atlassian.local",
                    Map.of(ConnectionSecrets.CLOUD_ID, "fake-cloud-id"));
            case GITHUB -> new OAuthGrant("fake-" + p + "-token", "fake-" + p + "-refresh",
                    clock.instant().plusSeconds(8 * 3600), "", "fake-bot", "https://github.local", Map.of());
        };
    }
}
