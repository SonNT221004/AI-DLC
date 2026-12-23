package com.aidlc.integrations.github;

import com.aidlc.contracts.workflow.RepositoryRef;
import com.aidlc.integrations.IntegrationException;
import com.aidlc.integrations.IntegrationException.Kind;
import com.aidlc.integrations.http.HttpSupport;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.http.MediaType;
import org.springframework.web.client.RestClient;

/** GitHub REST API (user access token của GitHub App). */
public class HttpGitHubClient implements GitHubClient {

    static final String SYSTEM = "github";
    static final MediaType GITHUB_JSON = MediaType.valueOf("application/vnd.github+json");

    private final RestClient http;
    private final String gitBaseUrl;
    private final String accessToken;

    public HttpGitHubClient(HttpSupport support, String apiBaseUrl, String gitBaseUrl, String accessToken) {
        this.http = support.client(apiBaseUrl, accessToken).mutate()
                .defaultHeader("X-GitHub-Api-Version", "2022-11-28")
                .defaultHeader("Accept", GITHUB_JSON.toString())
                .build();
        this.gitBaseUrl = gitBaseUrl;
        this.accessToken = accessToken;
    }

    @Override
    public RepositoryInfo getRepository(RepositoryRef repo) {
        JsonNode r = HttpSupport.call(SYSTEM, "get repo " + repo.fullName(), () -> http.get()
                .uri(repoPath(repo))
                .retrieve()
                .body(JsonNode.class));
        String defaultBranch = r.path("default_branch").asText("main");
        return new RepositoryInfo(r.path("full_name").asText(repo.fullName()), defaultBranch, r.path("html_url").asText(null),
                r.path("private").asBoolean(false), branchHead(repo, defaultBranch).isEmpty());
    }

    @Override
    public Optional<String> branchHead(RepositoryRef repo, String branch) {
        try {
            JsonNode ref = HttpSupport.call(SYSTEM, "get branch " + branch, () -> http.get()
                    .uri(repoPath(repo) + HttpSupport.path("git", "ref", "heads", branch))
                    .retrieve()
                    .body(JsonNode.class));
            return Optional.ofNullable(ref.path("object").path("sha").asText(null));
        } catch (IntegrationException e) {
            // 404: chưa có branch; 409: repo rỗng.
            if (e.kind() == Kind.NOT_FOUND || e.kind() == Kind.CONFLICT) {
                return Optional.empty();
            }
            throw e;
        }
    }

    @Override
    public Optional<PullRequest> findOpenPullRequest(RepositoryRef repo, String branch) {
        JsonNode list = HttpSupport.call(SYSTEM, "find PR for " + branch, () -> http.get()
                .uri(b -> b.path(repoPath(repo) + "/pulls")
                        .queryParam("state", "open")
                        .queryParam("head", "{head}")
                        .build(repo.owner() + ":" + branch))
                .retrieve()
                .body(JsonNode.class));
        return list != null && list.isArray() && !list.isEmpty() ? Optional.of(toPr(list.get(0), false)) : Optional.empty();
    }

    @Override
    public Optional<PullRequest> getPullRequest(RepositoryRef repo, int number) {
        try {
            JsonNode pr = HttpSupport.call(SYSTEM, "get PR #" + number, () -> http.get()
                    .uri(repoPath(repo) + "/pulls/" + number)
                    .retrieve()
                    .body(JsonNode.class));
            return Optional.of(toPr(pr, false));
        } catch (IntegrationException e) {
            if (e.kind() == Kind.NOT_FOUND) {
                return Optional.empty();
            }
            throw e;
        }
    }

    @Override
    public PullRequest upsertPullRequest(PullRequestUpsert req) {
        RepositoryRef repo = req.repo();
        PullRequest pr = findOpenPullRequest(repo, req.head())
                .map(existing -> update(repo, existing.number(), req))
                .orElseGet(() -> create(req));
        if (req.labels().isEmpty()) {
            return pr;
        }
        JsonNode labels = HttpSupport.call(SYSTEM, "label PR #" + pr.number(), () -> http.post()
                .uri(repoPath(repo) + "/issues/" + pr.number() + "/labels")
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("labels", req.labels()))
                .retrieve()
                .body(JsonNode.class));
        return new PullRequest(pr.number(), pr.url(), pr.state(), pr.merged(), pr.head(), pr.base(), pr.headSha(), pr.title(),
                names(labels), pr.created());
    }

    private PullRequest create(PullRequestUpsert req) {
        Map<String, Object> body = new HashMap<>();
        body.put("title", req.title());
        body.put("head", req.head());
        body.put("base", req.base());
        body.put("body", req.body());
        try {
            JsonNode pr = HttpSupport.call(SYSTEM, "create PR " + req.head() + " → " + req.base(), () -> http.post()
                    .uri(repoPath(req.repo()) + "/pulls")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(body)
                    .retrieve()
                    .body(JsonNode.class));
            return toPr(pr, true);
        } catch (IntegrationException e) {
            // 422 "A pull request already exists": lần tạo trước thành công nhưng mất response.
            if (e.kind() == Kind.INVALID) {
                Optional<PullRequest> existing = findOpenPullRequest(req.repo(), req.head());
                if (existing.isPresent()) {
                    return update(req.repo(), existing.get().number(), req);
                }
            }
            throw e;
        }
    }

    private PullRequest update(RepositoryRef repo, int number, PullRequestUpsert req) {
        JsonNode pr = HttpSupport.call(SYSTEM, "update PR #" + number, () -> http.patch()
                .uri(repoPath(repo) + "/pulls/" + number)
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("title", req.title(), "body", req.body(), "base", req.base()))
                .retrieve()
                .body(JsonNode.class));
        return toPr(pr, false);
    }

    @Override
    public void createTag(RepositoryRef repo, String name, String sha) {
        try {
            HttpSupport.run(SYSTEM, "create tag " + name, () -> http.post()
                    .uri(repoPath(repo) + "/git/refs")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(Map.of("ref", "refs/tags/" + name, "sha", sha))
                    .retrieve()
                    .toBodilessEntity());
        } catch (IntegrationException e) {
            if (e.kind() != Kind.INVALID) {
                throw e;
            }
            // 422 "Reference already exists".
            JsonNode ref = HttpSupport.call(SYSTEM, "get tag " + name, () -> http.get()
                    .uri(repoPath(repo) + HttpSupport.path("git", "ref", "tags", name))
                    .retrieve()
                    .body(JsonNode.class));
            String existing = ref.path("object").path("sha").asText();
            if (!sha.equals(existing)) {
                throw new IntegrationException(SYSTEM, Kind.CONFLICT, 422,
                        "tag " + name + " already points to " + existing + ", not " + sha, e);
            }
        }
    }

    @Override
    public GitRemote remote(RepositoryRef repo) {
        return new GitRemote(gitBaseUrl + "/" + repo.owner() + "/" + repo.name() + ".git", "x-access-token", accessToken);
    }

    private static String repoPath(RepositoryRef repo) {
        return HttpSupport.path("repos", repo.owner(), repo.name());
    }

    private static PullRequest toPr(JsonNode pr, boolean created) {
        return new PullRequest(
                pr.path("number").asInt(),
                pr.path("html_url").asText(null),
                pr.path("state").asText(null),
                pr.path("merged").asBoolean(false) || pr.hasNonNull("merged_at"),
                pr.path("head").path("ref").asText(null),
                pr.path("base").path("ref").asText(null),
                pr.path("head").path("sha").asText(null),
                pr.path("title").asText(null),
                names(pr.path("labels")),
                created);
    }

    private static List<String> names(JsonNode labels) {
        List<String> out = new ArrayList<>();
        if (labels != null && labels.isArray()) {
            labels.forEach(l -> out.add(l.path("name").asText()));
        }
        return out;
    }
}
