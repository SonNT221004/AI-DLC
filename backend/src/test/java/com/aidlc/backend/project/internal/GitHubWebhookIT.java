package com.aidlc.backend.project.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.aidlc.backend.IntegrationTestBase;
import com.aidlc.contracts.workflow.signal.ReviewDecision;
import com.aidlc.contracts.workflow.signal.ReviewResult;
import com.aidlc.contracts.workflow.signal.ReviewRoute;
import com.aidlc.contracts.github.GitHubWebhookSignature;
import com.aidlc.contracts.workflow.RepositoryRef;
import com.aidlc.integrations.github.FakeGitHubClient;
import com.aidlc.integrations.github.GitWorkspace;
import com.aidlc.integrations.github.PullRequestUpsert;
import com.aidlc.integrations.github.WebhookSink;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.ResultActions;

class GitHubWebhookIT extends IntegrationTestBase {

    UUID runningJob(Session admin) throws Exception {
        connectAll(admin);
        var project = json(mvc.perform(authed(post("/api/orgs/" + admin.orgId() + "/projects"), admin)
                        .content(body(JobLifecycleIT.projectBody(unique("shop")))))
                .andExpect(status().isCreated()).andReturn());
        var job = json(mvc.perform(authed(post("/api/orgs/" + admin.orgId() + "/projects/" + project.get("id").asText() + "/jobs"), admin)
                        .content(body(Map.of("intent", "x"))))
                .andExpect(status().isCreated()).andReturn());
        return UUID.fromString(job.get("id").asText());
    }

    ResultActions deliver(String event, String delivery, Object payload, String signatureSecret) throws Exception {
        byte[] raw = mapper.writeValueAsBytes(payload);
        var req = post(GitHubWebhookController.PATH).contentType(MediaType.APPLICATION_JSON).content(raw)
                .header("X-GitHub-Event", event).header("X-GitHub-Delivery", delivery);
        if (signatureSecret != null) {
            req.header("X-Hub-Signature-256", GitHubWebhookController.sign(signatureSecret, raw));
        }
        return mvc.perform(req);
    }

    static Map<String, Object> closed(UUID jobId, boolean merged) {
        return Map.of("action", "closed",
                "pull_request", Map.of("merged", merged, "head", Map.of("ref", "aidlc/" + jobId),
                        "merged_by", Map.of("login", "lead"), "labels", List.of()),
                "sender", Map.of("login", "lead"));
    }

    static Map<String, Object> changesRequested(UUID jobId, String... labels) {
        return Map.of("action", "submitted",
                "review", Map.of("state", "changes_requested", "body", "Sửa validate", "user", Map.of("login", "rev")),
                "pull_request", Map.of("head", Map.of("ref", "aidlc/" + jobId),
                        "labels", java.util.Arrays.stream(labels).map(l -> Map.of("name", l)).toList()));
    }

    @Test
    void rejectsMissingOrWrongSignature() throws Exception {
        UUID jobId = runningJob(signup());
        deliver("pull_request", "d-1", closed(jobId, true), null).andExpect(status().isUnauthorized());
        deliver("pull_request", "d-1", closed(jobId, true), "wrong-secret").andExpect(status().isUnauthorized());
        verify(workflows, never()).reviewResult(any(), any());
    }

    @Test
    void mergedPrApprovesOnceEvenWhenRedelivered() throws Exception {
        Session admin = signup();
        UUID jobId = runningJob(admin);
        String delivery = UUID.randomUUID().toString();
        deliver("pull_request", delivery, closed(jobId, true), WEBHOOK_SECRET)
                .andExpect(status().isAccepted()).andExpect(jsonPath("$.result").value("signalled"));
        deliver("pull_request", delivery, closed(jobId, true), WEBHOOK_SECRET)
                .andExpect(status().isAccepted()).andExpect(jsonPath("$.result").value("skipped"));

        ArgumentCaptor<ReviewResult> signal = ArgumentCaptor.forClass(ReviewResult.class);
        verify(workflows, times(1)).reviewResult(eq(jobId.toString()), signal.capture());
        assertThat(signal.getValue().decision()).isEqualTo(ReviewDecision.APPROVED);
        assertThat(signal.getValue().source()).isEqualTo("github");
        assertThat(signal.getValue().deliveryId()).isEqualTo(delivery);
        assertThat(signal.getValue().reviewer()).isEqualTo("lead");

        var history = json(mvc.perform(authed(get("/api/orgs/" + admin.orgId() + "/jobs/" + jobId + "/history"), admin)).andReturn());
        assertThat(history.findValuesAsText("kind")).containsExactly("STARTED", "REVIEW_RESULT");
    }

    @Test
    void closedWithoutMergeAbandons() throws Exception {
        UUID jobId = runningJob(signup());
        deliver("pull_request", UUID.randomUUID().toString(), closed(jobId, false), WEBHOOK_SECRET)
                .andExpect(status().isAccepted());
        ArgumentCaptor<ReviewResult> signal = ArgumentCaptor.forClass(ReviewResult.class);
        verify(workflows).reviewResult(eq(jobId.toString()), signal.capture());
        assertThat(signal.getValue().decision()).isEqualTo(ReviewDecision.ABANDON);
    }

    @Test
    void changesRequestedRoutesByLabel() throws Exception {
        UUID jobId = runningJob(signup());
        deliver("pull_request_review", UUID.randomUUID().toString(), changesRequested(jobId), WEBHOOK_SECRET)
                .andExpect(status().isAccepted());
        deliver("pull_request_review", UUID.randomUUID().toString(),
                changesRequested(jobId, "bug", GitHubWebhookController.DESIGN_LABEL), WEBHOOK_SECRET)
                .andExpect(status().isAccepted());

        ArgumentCaptor<ReviewResult> signal = ArgumentCaptor.forClass(ReviewResult.class);
        verify(workflows, times(2)).reviewResult(eq(jobId.toString()), signal.capture());
        assertThat(signal.getAllValues()).extracting(ReviewResult::route).containsExactly(ReviewRoute.CODE, ReviewRoute.DESIGN);
        assertThat(signal.getAllValues().get(0).comment()).isEqualTo("Sửa validate");
    }

    @Test
    void unrelatedEventsAndBranchesAreIgnored() throws Exception {
        deliver("push", "d-x", Map.of("ref", "refs/heads/main"), WEBHOOK_SECRET)
                .andExpect(status().isAccepted()).andExpect(jsonPath("$.result").value("ignored"));
        deliver("pull_request", "d-y", Map.of("action", "closed",
                        "pull_request", Map.of("merged", true, "head", Map.of("ref", "feature/x"))), WEBHOOK_SECRET)
                .andExpect(jsonPath("$.result").value("ignored"));
        deliver("pull_request", "d-z", closed(UUID.randomUUID(), true), WEBHOOK_SECRET)
                .andExpect(jsonPath("$.result").value("skipped"));
        verify(workflows, never()).reviewResult(any(), any());
    }

    @Test
    void signatureHelperMatchesGitHubFormat() {
        // Ví dụ trong tài liệu GitHub "Validating webhook deliveries".
        String sig = GitHubWebhookController.sign("It's a Secret to Everybody", "Hello, World!".getBytes(StandardCharsets.UTF_8));
        assertThat(sig).isEqualTo("sha256=757107ea0eb2509fc211221cce984b8a37570b6d7586c22c46f4379c8b043e17");
        assertThat(GitHubWebhookController.verify("", new byte[0], sig)).isFalse();
    }

    /** Hợp đồng với libs/integrations: webhook do fake GitHub giả lập phải được parse đúng. */
    @Test
    void webhooksFromFakeGitHubAreUnderstood(@TempDir Path tmp) throws Exception {
        UUID jobId = runningJob(signup());
        RepositoryRef repo = new RepositoryRef("acme", "shop", "main");
        String branch = RepositoryRef.jobBranch(jobId.toString());
        WebhookSink toBackend = (event, delivery, payload) -> {
            try {
                mvc.perform(post(GitHubWebhookController.PATH).contentType(MediaType.APPLICATION_JSON).content(payload)
                                .header(GitHubWebhookSignature.EVENT_HEADER, event)
                                .header(GitHubWebhookSignature.DELIVERY_HEADER, delivery)
                                .header(GitHubWebhookSignature.HEADER, GitHubWebhookSignature.sign(WEBHOOK_SECRET, payload)))
                        .andExpect(status().isAccepted()).andExpect(jsonPath("$.result").value("signalled"));
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        };
        var github = new FakeGitHubClient(tmp.resolve("remote"), "https://github.local", toBackend);
        try (GitWorkspace ws = GitWorkspace.checkout(github.remote(repo), branch, "main", tmp.resolve("ws"))) {
            Files.writeString(ws.dir().resolve("app.txt"), "v1");
            ws.commitAll("unit-a", GitWorkspace.BOT);
            ws.push();
        }
        int pr = github.upsertPullRequest(new PullRequestUpsert(repo, branch, null, "AIDLC", "", List.of())).number();

        github.simulateChangesRequested(repo, pr, "rev", "Sửa code", false);
        github.simulateChangesRequested(repo, pr, "rev", "Sửa thiết kế", true);
        github.simulateMerge(repo, pr, "lead");

        ArgumentCaptor<ReviewResult> signal = ArgumentCaptor.forClass(ReviewResult.class);
        verify(workflows, times(3)).reviewResult(eq(jobId.toString()), signal.capture());
        assertThat(signal.getAllValues()).extracting(ReviewResult::decision)
                .containsExactly(ReviewDecision.CHANGES_REQUESTED, ReviewDecision.CHANGES_REQUESTED, ReviewDecision.APPROVED);
        assertThat(signal.getAllValues()).extracting(ReviewResult::route)
                .containsExactly(ReviewRoute.CODE, ReviewRoute.DESIGN, null);
        assertThat(signal.getAllValues()).extracting(ReviewResult::reviewer).containsExactly("rev", "rev", "lead");
    }
}
