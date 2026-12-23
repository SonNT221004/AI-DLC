package com.aidlc.integrations;

import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.stubFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.verify;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.aidlc.contracts.connection.ConnectionProvider;
import com.aidlc.contracts.connection.ConnectionSecrets;
import com.aidlc.integrations.IntegrationException.Kind;
import com.aidlc.integrations.auth.CredentialsProvider;
import com.aidlc.integrations.confluence.FakeConfluenceClient;
import com.aidlc.integrations.confluence.HttpConfluenceClient;
import com.aidlc.integrations.github.FakeGitHubClient;
import com.aidlc.integrations.github.HttpGitHubClient;
import com.aidlc.integrations.github.WebhookSink;
import com.aidlc.integrations.jira.FakeJiraClient;
import com.aidlc.shared.secrets.SecretStore;
import com.aidlc.shared.secrets.SecretStoreAutoConfiguration;
import java.nio.file.Path;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class IntegrationClientsTest extends WireMockSupport {

    static final String ORG = "22222222-2222-2222-2222-222222222222";

    @TempDir
    Path tmp;

    final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(SecretStoreAutoConfiguration.class, IntegrationsAutoConfiguration.class))
            .withPropertyValues("aidlc.secrets.backend=memory");

    @Test
    void fakeModeIsDefaultAndKeepsOneFakeSetPerOrg() {
        runner.withPropertyValues("aidlc.integrations.fake.directory=" + tmp.toString().replace('\\', '/')).run(ctx -> {
            IntegrationClients clients = ctx.getBean(IntegrationClients.class);
            assertThat(clients.mode()).isEqualTo("fake");
            assertThat(clients.confluence(ORG)).isInstanceOf(FakeConfluenceClient.class).isSameAs(clients.confluence(ORG));
            assertThat(clients.jira(ORG)).isInstanceOf(FakeJiraClient.class);
            assertThat(clients.github(ORG)).isInstanceOf(FakeGitHubClient.class);
            assertThat(clients.confluence("other-org")).isNotSameAs(clients.confluence(ORG));
            assertThat(ctx.getBean(WebhookSink.class)).isSameAs(WebhookSink.NONE);
            assertThat(ctx).hasSingleBean(CredentialsProvider.class);
        });
    }

    @Test
    void realModeRejectsConnectionsMadeWithFakeOAuth() {
        runner.withPropertyValues("aidlc.integrations.mode=real").run(ctx -> {
            ctx.getBean(SecretStore.class).put(ConnectionSecrets.path(ORG, ConnectionProvider.GITHUB),
                    Map.of(ConnectionSecrets.ACCESS_TOKEN, "fake-github-token", ConnectionSecrets.MODE, "fake"));
            IntegrationClients clients = ctx.getBean(IntegrationClients.class);
            assertThatThrownBy(() -> clients.github(ORG))
                    .isInstanceOfSatisfying(IntegrationException.class, e -> assertThat(e.kind()).isEqualTo(Kind.NOT_CONNECTED));
            assertThatThrownBy(() -> clients.confluence(ORG))
                    .isInstanceOfSatisfying(IntegrationException.class, e -> assertThat(e.kind()).isEqualTo(Kind.NOT_CONNECTED));
            assertThatThrownBy(() -> clients.fakes(ORG)).isInstanceOf(IllegalStateException.class);
        });
    }

    @Test
    void realModeBuildsHttpClientsFromStoredToken() {
        stubFor(get(urlPathEqualTo("/ex/confluence/cloud-9/wiki/rest/api/content/5")).willReturn(okJson(
                "{\"id\": \"5\", \"title\": \"T\", \"version\": {\"number\": 1}}")));
        runner.withPropertyValues("aidlc.integrations.mode=real",
                "aidlc.integrations.atlassian.api-base-url=" + baseUrl(),
                "aidlc.integrations.github.api-base-url=" + baseUrl()).run(ctx -> {
            ctx.getBean(SecretStore.class).put(ConnectionSecrets.path(ORG, ConnectionProvider.ATLASSIAN), Map.of(
                    ConnectionSecrets.ACCESS_TOKEN, "real-token", ConnectionSecrets.CLOUD_ID, "cloud-9",
                    ConnectionSecrets.SITE_URL, "https://acme.atlassian.net", ConnectionSecrets.MODE, "real"));
            ctx.getBean(SecretStore.class).put(ConnectionSecrets.path(ORG, ConnectionProvider.GITHUB), Map.of(
                    ConnectionSecrets.ACCESS_TOKEN, "gh-token", ConnectionSecrets.MODE, "real"));
            IntegrationClients clients = ctx.getBean(IntegrationClients.class);

            assertThat(clients.confluence(ORG)).isInstanceOf(HttpConfluenceClient.class);
            assertThat(clients.confluence(ORG).getPage("5")).isPresent();
            assertThat(clients.github(ORG)).isInstanceOf(HttpGitHubClient.class);
        });
        verify(getRequestedFor(urlPathEqualTo("/ex/confluence/cloud-9/wiki/rest/api/content/5"))
                .withHeader("Authorization", equalTo("Bearer real-token")));
    }

    @Test
    void fakeWebhookSinkIsHttpWhenUrlAndSecretConfigured() {
        runner.withPropertyValues("aidlc.integrations.fake.webhook-url=http://localhost:1/api/webhooks/github",
                "aidlc.integrations.fake.webhook-secret=s").run(ctx ->
                assertThat(ctx.getBean(WebhookSink.class)).isNotSameAs(WebhookSink.NONE));
    }

    @Test
    void invalidModeFailsFast() {
        runner.withPropertyValues("aidlc.integrations.mode=sometimes").run(ctx -> assertThat(ctx).hasFailed());
    }
}
