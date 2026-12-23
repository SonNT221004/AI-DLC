package com.aidlc.integrations.github;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.aidlc.contracts.github.GitHubWebhookSignature;
import com.aidlc.contracts.workflow.RepositoryRef;
import com.aidlc.integrations.IntegrationException;
import com.aidlc.integrations.IntegrationException.Kind;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import org.eclipse.jgit.api.Git;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Fake GitHub là git bare repo thật: GitWorkspace clone/commit/push với nó như với GitHub. */
class FakeGitHubAndWorkspaceTest {

    static final RepositoryRef REPO = new RepositoryRef("acme", "shop", "main");
    static final String BRANCH = "aidlc/7c9e6679-7425-40de-944b-e07fc1f90ae7";
    static final ObjectMapper JSON = new ObjectMapper();

    @TempDir
    Path tmp;
    FakeGitHubClient github;

    @BeforeEach
    void setUp() {
        github = new FakeGitHubClient(tmp.resolve("remote"), "https://github.local", WebhookSink.NONE);
    }

    GitWorkspace checkout(String name) {
        return GitWorkspace.checkout(github.remote(REPO), BRANCH, "main", tmp.resolve(name));
    }

    @Test
    void newBranchStartsFromBaseAndPushes() throws Exception {
        String base = github.branchHead(REPO, "main").orElseThrow();
        assertThat(github.branchHead(REPO, BRANCH)).isEmpty();

        try (GitWorkspace ws = checkout("w1")) {
            assertThat(ws.head()).contains(base);
            assertThat(ws.dir().resolve("README.md")).exists();
            assertThat(ws.branch()).isEqualTo(BRANCH);
        }
        try (GitWorkspace ws = checkout("w2")) {
            Files.createDirectories(ws.dir().resolve("backend"));
            Files.writeString(ws.dir().resolve("backend/App.java"), "class App {}");
            String sha = ws.commitAll("unit-a: implement", GitWorkspace.BOT).orElseThrow();
            assertThat(ws.commitAll("nothing", GitWorkspace.BOT)).as("no empty commits").isEmpty();
            ws.push();
            assertThat(github.branchHead(REPO, BRANCH)).contains(sha);
            assertThat(github.branchHead(REPO, "main")).contains(base);
        }
        try (GitWorkspace ws = checkout("w3")) {
            assertThat(ws.dir().resolve("backend/App.java")).hasContent("class App {}");
            Files.delete(ws.dir().resolve("README.md"));
            ws.commitAll("remove readme", GitWorkspace.BOT).orElseThrow();
            ws.push();
        }
        try (GitWorkspace ws = checkout("w4")) {
            assertThat(ws.dir().resolve("README.md")).doesNotExist();
            try (Git git = Git.open(ws.dir().toFile())) {
                assertThat(git.log().call()).extracting(c -> c.getAuthorIdent().getName()).contains("AIDLC Bot");
            }
        }
    }

    @Test
    void divergedPushIsRejectedAsConflict() throws Exception {
        try (GitWorkspace a = checkout("a"); GitWorkspace b = checkout("b")) {
            Files.writeString(a.dir().resolve("a.txt"), "a");
            a.commitAll("a", GitWorkspace.BOT);
            a.push();
            Files.writeString(b.dir().resolve("b.txt"), "b");
            b.commitAll("b", GitWorkspace.BOT);
            assertThatThrownBy(b::push).isInstanceOfSatisfying(IntegrationException.class,
                    e -> assertThat(e.kind()).isEqualTo(Kind.CONFLICT));
        }
    }

    /** Checkout chính nhánh mặc định (bước 0.2 quét repo): clone đã có branch local. */
    @Test
    void checkoutOfDefaultBranchItself() throws Exception {
        try (GitWorkspace ws = GitWorkspace.checkout(github.remote(REPO), "main", "main", tmp.resolve("base"))) {
            assertThat(ws.branch()).isEqualTo("main");
            assertThat(ws.head()).isPresent();
            assertThat(ws.dir().resolve("README.md")).exists();
        }
    }

    @Test
    void checkoutRefusesNonEmptyDirectory() throws Exception {
        Files.createDirectories(tmp.resolve("busy"));
        Files.writeString(tmp.resolve("busy/x"), "x");
        assertThatThrownBy(() -> checkout("busy")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void emptyRemoteGetsOrphanBranch() throws Exception {
        Path bare = tmp.resolve("empty.git");
        Git.init().setBare(true).setDirectory(bare.toFile()).call().close();
        try (GitWorkspace ws = GitWorkspace.checkout(GitRemote.anonymous(bare.toUri().toString()), BRANCH, "main", tmp.resolve("e"))) {
            assertThat(ws.head()).isEmpty();
            Files.writeString(ws.dir().resolve("x.txt"), "x");
            ws.commitAll("first", GitWorkspace.BOT).orElseThrow();
            ws.push();
        }
        try (Git git = Git.open(bare.toFile())) {
            assertThat(git.getRepository().exactRef("refs/heads/" + BRANCH)).isNotNull();
        }
    }

    @Test
    void onePullRequestPerBranchAndHeadMustExist() throws Exception {
        assertThatThrownBy(() -> github.upsertPullRequest(new PullRequestUpsert(REPO, BRANCH, null, "t", "b", List.of())))
                .isInstanceOfSatisfying(IntegrationException.class, e -> assertThat(e.kind()).isEqualTo(Kind.INVALID));
        pushOneCommit("c1");

        PullRequest first = github.upsertPullRequest(new PullRequestUpsert(REPO, BRANCH, null, "t1", "b", List.of("aidlc")));
        PullRequest again = github.upsertPullRequest(new PullRequestUpsert(REPO, BRANCH, null, "t2", "b", List.of("x")));

        assertThat(first.created()).isTrue();
        assertThat(again.created()).isFalse();
        assertThat(again.number()).isEqualTo(first.number());
        assertThat(again.title()).isEqualTo("t2");
        assertThat(again.labels()).containsExactly("aidlc", "x");
        assertThat(again.url()).isEqualTo("https://github.local/acme/shop/pull/1");
        assertThat(github.findOpenPullRequest(REPO, BRANCH)).isPresent();
    }

    @Test
    void tagIsIdempotentForSameSha() throws Exception {
        String sha = pushOneCommit("c1");
        github.createTag(REPO, "aidlc-job-1", sha);
        github.createTag(REPO, "aidlc-job-1", sha);
        assertThat(github.tag(REPO, "aidlc-job-1")).contains(sha);
        String main = github.branchHead(REPO, "main").orElseThrow();
        assertThatThrownBy(() -> github.createTag(REPO, "aidlc-job-1", main))
                .isInstanceOfSatisfying(IntegrationException.class, e -> assertThat(e.kind()).isEqualTo(Kind.CONFLICT));
    }

    @Test
    void simulatedHumanActionsSendSignedGitHubWebhooks() throws Exception {
        List<String[]> received = new CopyOnWriteArrayList<>();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/webhooks/github", ex -> {
            byte[] body = ex.getRequestBody().readAllBytes();
            boolean ok = GitHubWebhookSignature.verify("s3cret", body,
                    ex.getRequestHeaders().getFirst(GitHubWebhookSignature.HEADER));
            received.add(new String[] {ex.getRequestHeaders().getFirst(GitHubWebhookSignature.EVENT_HEADER),
                    new String(body, StandardCharsets.UTF_8), String.valueOf(ok)});
            ex.sendResponseHeaders(ok ? 202 : 401, -1);
            ex.close();
        });
        server.start();
        try {
            github = new FakeGitHubClient(tmp.resolve("remote"), "https://github.local", WebhookSink.http(
                    "http://127.0.0.1:" + server.getAddress().getPort() + "/api/webhooks/github", "s3cret"));
            String sha = pushOneCommit("c1");
            int number = github.upsertPullRequest(new PullRequestUpsert(REPO, BRANCH, null, "t", "b", List.of())).number();

            github.simulateChangesRequested(REPO, number, "rev", "Sửa contract", true);
            PullRequest merged = github.simulateMerge(REPO, number, "lead");

            assertThat(merged.merged()).isTrue();
            assertThat(github.branchHead(REPO, "main")).as("fast-forward").contains(sha);
            assertThat(received).hasSize(2).allSatisfy(r -> assertThat(r[2]).isEqualTo("true"));

            JsonNode review = JSON.readTree(received.get(0)[1]);
            assertThat(received.get(0)[0]).isEqualTo("pull_request_review");
            assertThat(review.path("action").asText()).isEqualTo("submitted");
            assertThat(review.path("review").path("state").asText()).isEqualTo("changes_requested");
            assertThat(review.path("pull_request").path("head").path("ref").asText()).isEqualTo(BRANCH);
            assertThat(review.path("pull_request").path("labels").get(0).path("name").asText())
                    .isEqualTo(GitHubWebhookSignature.DESIGN_LABEL);

            JsonNode closed = JSON.readTree(received.get(1)[1]);
            assertThat(received.get(1)[0]).isEqualTo("pull_request");
            assertThat(closed.path("action").asText()).isEqualTo("closed");
            assertThat(closed.path("pull_request").path("merged").asBoolean()).isTrue();
            assertThat(closed.path("pull_request").path("merged_by").path("login").asText()).isEqualTo("lead");

            assertThatThrownBy(() -> github.simulateClose(REPO, number, "lead")).as("already closed")
                    .isInstanceOf(IntegrationException.class);
            assertThat(github.deliveries()).hasSize(2);
        } finally {
            server.stop(0);
        }
    }

    @Test
    void closeWithoutMergeLeavesBaseUntouched() throws Exception {
        String base = github.branchHead(REPO, "main").orElseThrow();
        pushOneCommit("c1");
        int number = github.upsertPullRequest(new PullRequestUpsert(REPO, BRANCH, null, "t", "b", List.of())).number();
        PullRequest closed = github.simulateClose(REPO, number, "lead");
        assertThat(closed.merged()).isFalse();
        assertThat(closed.state()).isEqualTo("closed");
        assertThat(github.branchHead(REPO, "main")).contains(base);
        JsonNode payload = JSON.readTree(github.deliveries().get(0).payload());
        assertThat(payload.path("pull_request").path("merged").asBoolean()).isFalse();
    }

    private String pushOneCommit(String dirName) throws Exception {
        try (GitWorkspace ws = checkout(dirName)) {
            Files.writeString(ws.dir().resolve(dirName + ".txt"), dirName);
            String sha = ws.commitAll(dirName, GitWorkspace.BOT).orElseThrow();
            ws.push();
            return sha;
        }
    }
}
