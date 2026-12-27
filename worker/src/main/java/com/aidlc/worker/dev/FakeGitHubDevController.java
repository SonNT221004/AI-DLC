package com.aidlc.worker.dev;

import com.aidlc.contracts.workflow.RepositoryRef;
import com.aidlc.integrations.IntegrationClients;
import com.aidlc.integrations.IntegrationException;
import com.aidlc.integrations.github.FakeGitHubClient;
import com.aidlc.integrations.github.PullRequest;
import java.util.List;
import java.util.Map;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Chỉ dev, chỉ khi {@code aidlc.integrations.mode=fake}: giả lập con người trên PR của GitHub fake
 * (merge, yêu cầu sửa, đóng). GitHub fake giao webhook có chữ ký HMAC tới backend như GitHub thật, nên
 * {@code scripts/e2e.sh} đi đúng luồng webhook → signal {@code reviewResult} (D-M9.4).
 *
 * <p>GitHub fake là của process worker (mỗi org một bộ), nên endpoint nằm ở worker (cổng 8082), không qua gateway.
 */
@RestController
@RequestMapping("/dev/fake-github/orgs/{orgId}")
@ConditionalOnProperty(name = "aidlc.integrations.mode", havingValue = "fake", matchIfMissing = true)
class FakeGitHubDevController {

    record Action(String actor, String comment, Boolean designChange, String baseBranch) {
    }

    private final IntegrationClients integrations;

    FakeGitHubDevController(IntegrationClients integrations) {
        this.integrations = integrations;
    }

    @PostMapping("/repos/{owner}/{repo}/pulls/{number}/merge")
    PullRequest merge(@PathVariable String orgId, @PathVariable String owner, @PathVariable String repo,
            @PathVariable int number, @RequestBody(required = false) Action action) {
        Action a = orEmpty(action);
        return github(orgId).simulateMerge(ref(owner, repo, a), number, actor(a, "reviewer"));
    }

    @PostMapping("/repos/{owner}/{repo}/pulls/{number}/request-changes")
    PullRequest requestChanges(@PathVariable String orgId, @PathVariable String owner, @PathVariable String repo,
            @PathVariable int number, @RequestBody(required = false) Action action) {
        Action a = orEmpty(action);
        return github(orgId).simulateChangesRequested(ref(owner, repo, a), number, actor(a, "reviewer"), a.comment(),
                Boolean.TRUE.equals(a.designChange()));
    }

    @PostMapping("/repos/{owner}/{repo}/pulls/{number}/close")
    PullRequest close(@PathVariable String orgId, @PathVariable String owner, @PathVariable String repo,
            @PathVariable int number, @RequestBody(required = false) Action action) {
        Action a = orEmpty(action);
        return github(orgId).simulateClose(ref(owner, repo, a), number, actor(a, "reviewer"));
    }

    /** Webhook GitHub fake đã giao (event, delivery id). */
    @GetMapping("/deliveries")
    List<FakeGitHubClient.Delivery> deliveries(@PathVariable String orgId) {
        return github(orgId).deliveries();
    }

    @GetMapping("/repos/{owner}/{repo}/tags/{tag}")
    ResponseEntity<Map<String, String>> tag(@PathVariable String orgId, @PathVariable String owner, @PathVariable String repo,
            @PathVariable String tag) {
        return github(orgId).tag(new RepositoryRef(owner, repo, "main"), tag)
                .map(sha -> ResponseEntity.ok(Map.of("tag", tag, "sha", sha)))
                .orElseGet(() -> ResponseEntity.notFound().build());
    }

    @ExceptionHandler(IntegrationException.class)
    ResponseEntity<Map<String, String>> integrationError(IntegrationException e) {
        HttpStatus status = switch (e.kind()) {
            case NOT_FOUND -> HttpStatus.NOT_FOUND;
            case CONFLICT -> HttpStatus.CONFLICT;
            case INVALID -> HttpStatus.UNPROCESSABLE_ENTITY;
            default -> HttpStatus.BAD_GATEWAY;
        };
        return ResponseEntity.status(status).body(Map.of("error", e.kind().name(), "message", String.valueOf(e.getMessage())));
    }

    private FakeGitHubClient github(String orgId) {
        return integrations.fakes(orgId).github();
    }

    private static Action orEmpty(Action a) {
        return a == null ? new Action(null, null, null, null) : a;
    }

    private static String actor(Action a, String fallback) {
        return a.actor() == null || a.actor().isBlank() ? fallback : a.actor();
    }

    private static RepositoryRef ref(String owner, String repo, Action a) {
        return new RepositoryRef(owner, repo, a.baseBranch() == null || a.baseBranch().isBlank() ? "main" : a.baseBranch());
    }
}
