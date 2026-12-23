package com.aidlc.integrations.jira;

import com.aidlc.integrations.IntegrationException;
import com.aidlc.integrations.IntegrationException.Kind;
import com.aidlc.integrations.http.HttpSupport;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.http.MediaType;
import org.springframework.web.client.RestClient;

/**
 * Jira Cloud REST v3 qua OAuth 3LO: {@code <api>/ex/jira/<cloudId>/rest/api/3}. Tìm issue theo label
 * idempotent bằng {@code POST /search/jql}. Task gắn vào epic qua trường {@code parent}.
 */
public class HttpJiraClient implements JiraClient {

    static final String SYSTEM = "jira";
    private static final List<String> FIELDS = List.of("summary", "status", "issuetype", "parent", "labels");

    private final RestClient http;
    private final String siteUrl;

    public HttpJiraClient(HttpSupport support, String apiBaseUrl, String cloudId, String siteUrl, String accessToken) {
        this.http = support.client(apiBaseUrl + HttpSupport.path("ex", "jira", cloudId, "rest", "api", "3"), accessToken);
        this.siteUrl = siteUrl;
    }

    @Override
    public Optional<JiraIssue> findByIdempotencyKey(String projectKey, String idempotencyKey) {
        return search(projectKey, IssueUpsert.label(idempotencyKey)).map(i -> toIssue(i, false));
    }

    @Override
    public JiraIssue upsertIssue(IssueUpsert req) {
        Optional<JsonNode> existing = search(req.projectKey(), req.idempotencyLabel());
        if (existing.isPresent()) {
            String key = existing.get().path("key").asText();
            Map<String, Object> fields = new HashMap<>();
            fields.put("summary", req.summary());
            fields.put("description", Adf.document(req.description()));
            HttpSupport.run(SYSTEM, "update issue " + key, () -> http.put()
                    .uri(HttpSupport.path("issue", key))
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(Map.of("fields", fields))
                    .retrieve()
                    .toBodilessEntity());
            return get(key, false);
        }
        Map<String, Object> fields = new HashMap<>();
        fields.put("project", Map.of("key", req.projectKey()));
        fields.put("issuetype", Map.of("name", req.issueType()));
        fields.put("summary", req.summary());
        fields.put("description", Adf.document(req.description()));
        fields.put("labels", List.of(req.idempotencyLabel()));
        if (req.parentKey() != null) {
            fields.put("parent", Map.of("key", req.parentKey()));
        }
        JsonNode created = HttpSupport.call(SYSTEM, "create " + req.issueType() + " in " + req.projectKey(), () -> http.post()
                .uri("/issue")
                .contentType(MediaType.APPLICATION_JSON)
                .accept(MediaType.APPLICATION_JSON)
                .body(Map.of("fields", fields))
                .retrieve()
                .body(JsonNode.class));
        return get(created.path("key").asText(), true);
    }

    @Override
    public JiraIssue transition(String issueKey, String status) {
        JiraIssue current = get(issueKey, false);
        if (status.equalsIgnoreCase(current.status())) {
            return current;
        }
        JsonNode result = HttpSupport.call(SYSTEM, "list transitions of " + issueKey, () -> http.get()
                .uri(HttpSupport.path("issue", issueKey, "transitions"))
                .accept(MediaType.APPLICATION_JSON)
                .retrieve()
                .body(JsonNode.class));
        String transitionId = null;
        for (JsonNode t : result.path("transitions")) {
            if (status.equalsIgnoreCase(t.path("to").path("name").asText()) || status.equalsIgnoreCase(t.path("name").asText())) {
                transitionId = t.path("id").asText();
                break;
            }
        }
        if (transitionId == null) {
            throw new IntegrationException(SYSTEM, Kind.INVALID,
                    "no transition from '" + current.status() + "' to '" + status + "' for " + issueKey);
        }
        String id = transitionId;
        HttpSupport.run(SYSTEM, "transition " + issueKey + " → " + status, () -> http.post()
                .uri(HttpSupport.path("issue", issueKey, "transitions"))
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("transition", Map.of("id", id)))
                .retrieve()
                .toBodilessEntity());
        return get(issueKey, false);
    }

    private Optional<JsonNode> search(String projectKey, String label) {
        String jql = "project = \"" + projectKey.replace("\"", "") + "\" AND labels = \"" + label + "\" ORDER BY created ASC";
        JsonNode result = HttpSupport.call(SYSTEM, "search " + label, () -> http.post()
                .uri("/search/jql")
                .contentType(MediaType.APPLICATION_JSON)
                .accept(MediaType.APPLICATION_JSON)
                .body(Map.of("jql", jql, "fields", FIELDS, "maxResults", 1))
                .retrieve()
                .body(JsonNode.class));
        JsonNode issues = result == null ? null : result.path("issues");
        return issues == null || !issues.isArray() || issues.isEmpty() ? Optional.empty() : Optional.of(issues.get(0));
    }

    private JiraIssue get(String key, boolean created) {
        JsonNode issue = HttpSupport.call(SYSTEM, "get issue " + key, () -> http.get()
                .uri(b -> b.path(HttpSupport.path("issue", key)).queryParam("fields", String.join(",", FIELDS)).build())
                .accept(MediaType.APPLICATION_JSON)
                .retrieve()
                .body(JsonNode.class));
        return toIssue(issue, created);
    }

    private JiraIssue toIssue(JsonNode i, boolean created) {
        JsonNode f = i.path("fields");
        String key = i.path("key").asText();
        return new JiraIssue(
                i.path("id").asText(),
                key,
                f.path("issuetype").path("name").asText(null),
                f.path("summary").asText(null),
                f.path("status").path("name").asText(null),
                f.path("parent").path("key").asText(null),
                (siteUrl == null ? "" : siteUrl) + "/browse/" + key,
                created);
    }
}
