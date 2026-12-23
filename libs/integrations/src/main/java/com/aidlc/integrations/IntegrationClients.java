package com.aidlc.integrations;

import com.aidlc.contracts.connection.ConnectionProvider;
import com.aidlc.integrations.IntegrationException.Kind;
import com.aidlc.integrations.auth.Credentials;
import com.aidlc.integrations.auth.CredentialsProvider;
import com.aidlc.integrations.confluence.ConfluenceClient;
import com.aidlc.integrations.confluence.FakeConfluenceClient;
import com.aidlc.integrations.confluence.HttpConfluenceClient;
import com.aidlc.integrations.github.FakeGitHubClient;
import com.aidlc.integrations.github.GitHubClient;
import com.aidlc.integrations.github.HttpGitHubClient;
import com.aidlc.integrations.github.WebhookSink;
import com.aidlc.integrations.http.HttpSupport;
import com.aidlc.integrations.jira.FakeJiraClient;
import com.aidlc.integrations.jira.HttpJiraClient;
import com.aidlc.integrations.jira.JiraClient;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Lấy client Confluence / Jira / GitHub cho một org theo {@code aidlc.integrations.mode}.
 * <ul>
 *   <li>{@code fake}: client trong bộ nhớ, mỗi org một bộ, sống theo process worker. Không đọc token.</li>
 *   <li>{@code real}: mỗi lần gọi đọc token còn hạn từ SecretStore rồi tạo client HTTP. Kết nối tạo
 *       ở chế độ OAuth fake bị từ chối (NOT_CONNECTED), vì token giả không gọi được API thật.</li>
 * </ul>
 */
public class IntegrationClients {

    private final IntegrationsProperties props;
    private final CredentialsProvider credentials;
    private final HttpSupport http;
    private final WebhookSink webhookSink;
    private final Map<String, Fakes> fakes = new ConcurrentHashMap<>();

    public IntegrationClients(IntegrationsProperties props, CredentialsProvider credentials, HttpSupport http, WebhookSink webhookSink) {
        this.props = props;
        this.credentials = credentials;
        this.http = http;
        this.webhookSink = webhookSink;
    }

    public String mode() {
        return props.mode();
    }

    public ConfluenceClient confluence(String orgId) {
        if (props.isFake()) {
            return fakes(orgId).confluence();
        }
        Credentials c = real(orgId, ConnectionProvider.ATLASSIAN);
        return new HttpConfluenceClient(http, props.atlassian().apiBaseUrl(), cloudId(c), c.siteUrl(), c.accessToken());
    }

    public JiraClient jira(String orgId) {
        if (props.isFake()) {
            return fakes(orgId).jira();
        }
        Credentials c = real(orgId, ConnectionProvider.ATLASSIAN);
        return new HttpJiraClient(http, props.atlassian().apiBaseUrl(), cloudId(c), c.siteUrl(), c.accessToken());
    }

    public GitHubClient github(String orgId) {
        if (props.isFake()) {
            return fakes(orgId).github();
        }
        Credentials c = real(orgId, ConnectionProvider.GITHUB);
        return new HttpGitHubClient(http, props.github().apiBaseUrl(), props.github().gitBaseUrl(), c.accessToken());
    }

    /** Bộ fake của org (để test, trang dev giả lập review PR). Chỉ có ở chế độ fake. */
    public Fakes fakes(String orgId) {
        if (!props.isFake()) {
            throw new IllegalStateException("fake integrations are only available when aidlc.integrations.mode=fake");
        }
        return fakes.computeIfAbsent(orgId, id -> new Fakes(
                new FakeConfluenceClient(props.fake().atlassianSiteUrl()),
                new FakeJiraClient(props.fake().atlassianSiteUrl()),
                new FakeGitHubClient(props.fake().directory().resolve(safeDir(id)), props.fake().githubWebUrl(), webhookSink)));
    }

    public record Fakes(FakeConfluenceClient confluence, FakeJiraClient jira, FakeGitHubClient github) {
    }

    private Credentials real(String orgId, ConnectionProvider provider) {
        Credentials c = credentials.get(orgId, provider);
        if (IntegrationsProperties.FAKE.equals(c.mode())) {
            throw new IntegrationException(provider == ConnectionProvider.ATLASSIAN ? "atlassian" : "github", Kind.NOT_CONNECTED,
                    "connection of org " + orgId + " was made with fake OAuth; reconnect with real OAuth");
        }
        return c;
    }

    private static String cloudId(Credentials c) {
        if (c.cloudId() == null || c.cloudId().isBlank()) {
            throw new IntegrationException("atlassian", Kind.NOT_CONNECTED, "Atlassian connection has no cloud_id; reconnect");
        }
        return c.cloudId();
    }

    private static String safeDir(String orgId) {
        if (!orgId.matches("[A-Za-z0-9._-]+") || orgId.contains("..")) {
            throw new IllegalArgumentException("invalid org id: " + orgId);
        }
        return orgId;
    }
}
