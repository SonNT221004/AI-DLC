package com.aidlc.integrations;

import com.aidlc.integrations.auth.CredentialsProvider;
import com.aidlc.integrations.auth.OAuthTokenRefresher;
import com.aidlc.integrations.auth.SecretStoreCredentialsProvider;
import com.aidlc.integrations.github.WebhookSink;
import com.aidlc.integrations.http.HttpSupport;
import com.aidlc.shared.secrets.SecretStore;
import com.aidlc.shared.secrets.SecretStoreAutoConfiguration;
import java.time.Clock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;

/** Bean {@link IntegrationClients} và các phần phụ (token, HTTP, webhook của fake GitHub). */
@AutoConfiguration(after = SecretStoreAutoConfiguration.class)
@EnableConfigurationProperties(IntegrationsProperties.class)
public class IntegrationsAutoConfiguration {

    private static final Logger log = LoggerFactory.getLogger(IntegrationsAutoConfiguration.class);

    @Bean
    @ConditionalOnMissingBean
    public HttpSupport integrationsHttpSupport(IntegrationsProperties props) {
        return new HttpSupport(props.http());
    }

    @Bean
    @ConditionalOnMissingBean
    public CredentialsProvider integrationsCredentialsProvider(SecretStore store, IntegrationsProperties props,
                                                               HttpSupport http, ObjectProvider<Clock> clock) {
        Clock c = clock.getIfAvailable(Clock::systemUTC);
        return new SecretStoreCredentialsProvider(store, new OAuthTokenRefresher(props, http, c), c);
    }

    @Bean
    @ConditionalOnMissingBean
    public WebhookSink fakeGitHubWebhookSink(IntegrationsProperties props) {
        var fake = props.fake();
        if (fake.webhookUrl() == null || fake.webhookSecret() == null) {
            return WebhookSink.NONE;
        }
        return WebhookSink.http(fake.webhookUrl(), fake.webhookSecret());
    }

    @Bean
    @ConditionalOnMissingBean
    public IntegrationClients integrationClients(IntegrationsProperties props, CredentialsProvider credentials,
                                                 HttpSupport http, WebhookSink sink) {
        if (props.isFake()) {
            log.info("Integrations: FAKE (in-memory Confluence/Jira, git bare repos in {}, webhooks → {})",
                    props.fake().directory().toAbsolutePath(), props.fake().webhookUrl() == null ? "memory only" : props.fake().webhookUrl());
        } else {
            log.info("Integrations: REAL (Atlassian {}, GitHub {})", props.atlassian().apiBaseUrl(), props.github().apiBaseUrl());
        }
        return new IntegrationClients(props, credentials, http, sink);
    }
}
