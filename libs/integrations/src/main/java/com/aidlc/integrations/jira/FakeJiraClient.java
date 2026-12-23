package com.aidlc.integrations.jira;

import com.aidlc.integrations.IntegrationException;
import com.aidlc.integrations.IntegrationException.Kind;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Jira giả trong bộ nhớ. Workflow trạng thái: {@value #TODO} → {@value #IN_PROGRESS} →
 * {@value #IN_REVIEW} → {@value #DONE}, chuyển tự do giữa các trạng thái đó. Mỗi org một instance.
 */
public class FakeJiraClient implements JiraClient {

    public static final String TODO = "To Do";
    public static final String IN_PROGRESS = "In Progress";
    public static final String IN_REVIEW = "In Review";
    public static final String DONE = "Done";
    private static final Set<String> STATUSES = Set.of(TODO, IN_PROGRESS, IN_REVIEW, DONE);

    private final String siteUrl;
    private final AtomicLong ids = new AtomicLong(10_000);
    private final Map<String, AtomicInteger> counters = new ConcurrentHashMap<>();
    private final Map<String, JiraIssue> byKey = new ConcurrentHashMap<>();
    private final Map<String, String> keyByLabel = new ConcurrentHashMap<>();
    private final Map<String, String> descriptions = new ConcurrentHashMap<>();

    public FakeJiraClient(String siteUrl) {
        this.siteUrl = siteUrl;
    }

    @Override
    public Optional<JiraIssue> findByIdempotencyKey(String projectKey, String idempotencyKey) {
        return Optional.ofNullable(keyByLabel.get(projectKey + ":" + IssueUpsert.label(idempotencyKey)))
                .map(byKey::get)
                .map(i -> copy(i, false));
    }

    @Override
    public synchronized JiraIssue upsertIssue(IssueUpsert req) {
        if (req.parentKey() != null) {
            JiraIssue parent = byKey.get(req.parentKey());
            if (parent == null) {
                throw new IntegrationException("jira", Kind.INVALID, 400, "parent " + req.parentKey() + " not found", null);
            }
        }
        String labelKey = req.projectKey() + ":" + req.idempotencyLabel();
        String key = keyByLabel.get(labelKey);
        if (key != null) {
            JiraIssue cur = byKey.get(key);
            var updated = new JiraIssue(cur.id(), key, cur.issueType(), req.summary(), cur.status(), cur.parentKey(), cur.url(), false);
            byKey.put(key, updated);
            descriptions.put(key, req.description());
            return updated;
        }
        key = req.projectKey() + "-" + counters.computeIfAbsent(req.projectKey(), k -> new AtomicInteger()).incrementAndGet();
        var issue = new JiraIssue(String.valueOf(ids.incrementAndGet()), key, req.issueType(), req.summary(), TODO,
                req.parentKey(), siteUrl + "/browse/" + key, true);
        byKey.put(key, issue);
        keyByLabel.put(labelKey, key);
        descriptions.put(key, req.description());
        return issue;
    }

    @Override
    public synchronized JiraIssue transition(String issueKey, String status) {
        JiraIssue cur = byKey.get(issueKey);
        if (cur == null) {
            throw new IntegrationException("jira", Kind.NOT_FOUND, 404, "issue " + issueKey + " not found", null);
        }
        String target = STATUSES.stream().filter(s -> s.equalsIgnoreCase(status)).findFirst().orElseThrow(() ->
                new IntegrationException("jira", Kind.INVALID, "no transition from '" + cur.status() + "' to '" + status + "' for " + issueKey));
        var updated = new JiraIssue(cur.id(), cur.key(), cur.issueType(), cur.summary(), target, cur.parentKey(), cur.url(), false);
        byKey.put(issueKey, updated);
        return updated;
    }

    public List<JiraIssue> issues() {
        return new ArrayList<>(byKey.values());
    }

    public Optional<String> description(String issueKey) {
        return Optional.ofNullable(descriptions.get(issueKey));
    }

    private static JiraIssue copy(JiraIssue i, boolean created) {
        return new JiraIssue(i.id(), i.key(), i.issueType(), i.summary(), i.status(), i.parentKey(), i.url(), created);
    }
}
