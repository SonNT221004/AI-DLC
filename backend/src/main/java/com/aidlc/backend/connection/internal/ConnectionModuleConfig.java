package com.aidlc.backend.connection.internal;

import com.aidlc.backend.platform.persistence.ModuleSchema;
import com.aidlc.contracts.connection.ConnectionProvider;
import java.time.Clock;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.client.RestClient;

@Configuration
@EnableConfigurationProperties(ConnectionProperties.class)
class ConnectionModuleConfig {

    private static final Logger log = LoggerFactory.getLogger(ConnectionModuleConfig.class);

    @Bean
    ModuleSchema connectionSchema() {
        return ModuleSchema.of("connection");
    }

    /** {@code aidlc.connections.mode=fake}: provider giả; {@code real}: Atlassian + GitHub App thật. */
    @Bean
    OAuthClients oauthClients(ConnectionProperties props, RestClient.Builder http, Clock clock) {
        if (props.fake()) {
            log.warn("Connections run in FAKE mode: OAuth consent is simulated, tokens are fake");
            return new OAuthClients(List.of(
                    new FakeOAuthClient(ConnectionProvider.ATLASSIAN, props.publicBaseUrl(), clock),
                    new FakeOAuthClient(ConnectionProvider.GITHUB, props.publicBaseUrl(), clock)));
        }
        if (!"real".equals(props.mode())) {
            throw new IllegalStateException("aidlc.connections.mode must be fake or real, was " + props.mode());
        }
        return new OAuthClients(List.of(
                new AtlassianOAuthClient(props.atlassian(), http, clock),
                new GitHubAppOAuthClient(props.github(), http, clock)));
    }
}
