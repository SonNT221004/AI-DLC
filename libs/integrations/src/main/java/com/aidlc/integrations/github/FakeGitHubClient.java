package com.aidlc.integrations.github;

import com.aidlc.contracts.github.GitHubWebhookSignature;
import com.aidlc.contracts.workflow.RepositoryRef;
import com.aidlc.integrations.IntegrationException;
import com.aidlc.integrations.IntegrationException.Kind;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import org.eclipse.jgit.api.Git;
import org.eclipse.jgit.api.errors.GitAPIException;
import org.eclipse.jgit.lib.CommitBuilder;
import org.eclipse.jgit.lib.Constants;
import org.eclipse.jgit.lib.FileMode;
import org.eclipse.jgit.lib.ObjectId;
import org.eclipse.jgit.lib.ObjectInserter;
import org.eclipse.jgit.lib.Ref;
import org.eclipse.jgit.lib.RefUpdate;
import org.eclipse.jgit.lib.Repository;
import org.eclipse.jgit.lib.TreeFormatter;
import org.eclipse.jgit.revwalk.RevWalk;
import org.eclipse.jgit.storage.file.FileRepositoryBuilder;

/**
 * GitHub giả: mỗi repo là một git bare repo thật trên đĩa ({@code <root>/<owner>/<name>.git}), nên
 * {@link GitWorkspace} clone/push y như với GitHub thật. PR, label, tag giữ trong bộ nhớ (tag ghi
 * vào bare repo). Repo được tạo khi dùng lần đầu, có một commit README trên base branch.
 *
 * <p>Các hàm {@code simulate*} giả lập con người (merge, yêu cầu sửa, đóng PR) và giao webhook
 * đúng định dạng GitHub qua {@link WebhookSink}.
 */
public class FakeGitHubClient implements GitHubClient {

    private static final ObjectMapper JSON = new ObjectMapper();

    /** Webhook đã giao (để test và trang dev xem). */
    public record Delivery(String event, String deliveryId, String payload) {
    }

    private static final class Pr {
        final int number;
        final String head;
        String base;
        String title;
        String body;
        final Set<String> labels = new LinkedHashSet<>();
        String state = "open";
        boolean merged;

        Pr(int number, String head) {
            this.number = number;
            this.head = head;
        }
    }

    private final Path root;
    private final String webUrl;
    private final WebhookSink sink;
    private final Map<String, List<Pr>> pulls = new ConcurrentHashMap<>();
    private final List<Delivery> deliveries = new CopyOnWriteArrayList<>();

    public FakeGitHubClient(Path root, String webUrl, WebhookSink sink) {
        this.root = root;
        this.webUrl = webUrl;
        this.sink = sink;
    }

    @Override
    public synchronized RepositoryInfo getRepository(RepositoryRef repo) {
        ensureRepository(repo);
        return new RepositoryInfo(repo.fullName(), repo.baseBranch(), webUrl + "/" + repo.fullName(), true,
                branchHead(repo, repo.baseBranch()).isEmpty());
    }

    @Override
    public Optional<String> branchHead(RepositoryRef repo, String branch) {
        return ref(repo, Constants.R_HEADS + branch);
    }

    @Override
    public synchronized Optional<PullRequest> findOpenPullRequest(RepositoryRef repo, String branch) {
        return prs(repo).stream().filter(p -> p.head.equals(branch) && "open".equals(p.state)).findFirst()
                .map(p -> view(repo, p, false));
    }

    @Override
    public synchronized Optional<PullRequest> getPullRequest(RepositoryRef repo, int number) {
        return find(repo, number).map(p -> view(repo, p, false));
    }

    @Override
    public synchronized PullRequest upsertPullRequest(PullRequestUpsert req) {
        RepositoryRef repo = req.repo();
        ensureRepository(repo);
        if (branchHead(repo, req.head()).isEmpty()) {
            throw new IntegrationException("github", Kind.INVALID, 422, "head branch " + req.head() + " does not exist", null);
        }
        if (branchHead(repo, req.base()).isEmpty()) {
            throw new IntegrationException("github", Kind.INVALID, 422, "base branch " + req.base() + " does not exist", null);
        }
        List<Pr> list = prs(repo);
        Optional<Pr> open = list.stream().filter(p -> p.head.equals(req.head()) && "open".equals(p.state)).findFirst();
        boolean created = open.isEmpty();
        Pr pr = open.orElseGet(() -> {
            Pr p = new Pr(list.size() + 1, req.head());
            list.add(p);
            return p;
        });
        pr.base = req.base();
        pr.title = req.title();
        pr.body = req.body();
        pr.labels.addAll(req.labels());
        return view(repo, pr, created);
    }

    @Override
    public synchronized void createTag(RepositoryRef repo, String name, String sha) {
        ensureRepository(repo);
        Optional<String> existing = ref(repo, Constants.R_TAGS + name);
        if (existing.isPresent()) {
            if (!existing.get().equals(sha)) {
                throw new IntegrationException("github", Kind.CONFLICT, 422,
                        "tag " + name + " already points to " + existing.get() + ", not " + sha, null);
            }
            return;
        }
        try (Repository r = open(repo)) {
            ObjectId id = ObjectId.fromString(sha);
            if (!r.getObjectDatabase().has(id)) {
                throw new IntegrationException("github", Kind.INVALID, 422, "object " + sha + " does not exist", null);
            }
            RefUpdate u = r.updateRef(Constants.R_TAGS + name);
            u.setNewObjectId(id);
            u.update();
        } catch (IOException e) {
            throw new IntegrationException("github", Kind.UNAVAILABLE, 0, "create tag: " + e.getMessage(), e);
        }
    }

    @Override
    public synchronized GitRemote remote(RepositoryRef repo) {
        return GitRemote.anonymous(ensureRepository(repo).toUri().toString());
    }

    // ---- giả lập con người --------------------------------------------------------------------

    /** Merge PR (fast-forward base) rồi giao webhook {@code pull_request} closed, merged. */
    public synchronized PullRequest simulateMerge(RepositoryRef repo, int number, String mergedBy) {
        Pr pr = openPr(repo, number);
        String head = branchHead(repo, pr.head).orElseThrow();
        try (Repository r = open(repo); RevWalk walk = new RevWalk(r)) {
            Optional<String> base = branchHead(repo, pr.base);
            if (base.isPresent() && !walk.isMergedInto(walk.parseCommit(ObjectId.fromString(base.get())),
                    walk.parseCommit(ObjectId.fromString(head)))) {
                throw new IntegrationException("github", Kind.CONFLICT, 405, "PR #" + number + " is not fast-forwardable", null);
            }
            RefUpdate u = r.updateRef(Constants.R_HEADS + pr.base);
            u.setNewObjectId(ObjectId.fromString(head));
            u.update();
        } catch (IOException e) {
            throw new IntegrationException("github", Kind.UNAVAILABLE, 0, "merge: " + e.getMessage(), e);
        }
        pr.state = "closed";
        pr.merged = true;
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("action", "closed");
        payload.put("pull_request", prPayload(repo, pr, Map.of("login", mergedBy)));
        payload.put("repository", Map.of("full_name", repo.fullName()));
        payload.put("sender", Map.of("login", mergedBy));
        deliver("pull_request", payload);
        return view(repo, pr, false);
    }

    /**
     * Review "Request changes" rồi giao webhook {@code pull_request_review}. {@code designChange} gắn
     * label {@value GitHubWebhookSignature#DESIGN_LABEL} trước khi review (route về 3.1).
     */
    public synchronized PullRequest simulateChangesRequested(RepositoryRef repo, int number, String reviewer, String comment,
                                                             boolean designChange) {
        Pr pr = openPr(repo, number);
        if (designChange) {
            pr.labels.add(GitHubWebhookSignature.DESIGN_LABEL);
        }
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("action", "submitted");
        payload.put("review", Map.of("state", "changes_requested", "body", comment == null ? "" : comment,
                "user", Map.of("login", reviewer)));
        payload.put("pull_request", prPayload(repo, pr, null));
        payload.put("repository", Map.of("full_name", repo.fullName()));
        payload.put("sender", Map.of("login", reviewer));
        deliver("pull_request_review", payload);
        return view(repo, pr, false);
    }

    /** Đóng PR không merge rồi giao webhook {@code pull_request} closed. */
    public synchronized PullRequest simulateClose(RepositoryRef repo, int number, String by) {
        Pr pr = openPr(repo, number);
        pr.state = "closed";
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("action", "closed");
        payload.put("pull_request", prPayload(repo, pr, null));
        payload.put("repository", Map.of("full_name", repo.fullName()));
        payload.put("sender", Map.of("login", by));
        deliver("pull_request", payload);
        return view(repo, pr, false);
    }

    public List<Delivery> deliveries() {
        return List.copyOf(deliveries);
    }

    public Optional<String> tag(RepositoryRef repo, String name) {
        return ref(repo, Constants.R_TAGS + name);
    }

    // ---- nội bộ -------------------------------------------------------------------------------

    private void deliver(String event, Map<String, Object> payload) {
        String id = UUID.randomUUID().toString();
        byte[] body;
        try {
            body = JSON.writeValueAsBytes(payload);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
        deliveries.add(new Delivery(event, id, new String(body, StandardCharsets.UTF_8)));
        sink.deliver(event, id, body);
    }

    private Map<String, Object> prPayload(RepositoryRef repo, Pr pr, Map<String, Object> mergedBy) {
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("number", pr.number);
        p.put("html_url", prUrl(repo, pr));
        p.put("state", pr.state);
        p.put("merged", pr.merged);
        p.put("merged_by", mergedBy);
        p.put("title", pr.title);
        p.put("body", pr.body);
        p.put("head", Map.of("ref", pr.head, "sha", branchHead(repo, pr.head).orElse("")));
        p.put("base", Map.of("ref", pr.base));
        p.put("labels", pr.labels.stream().map(l -> Map.of("name", l)).toList());
        return p;
    }

    private PullRequest view(RepositoryRef repo, Pr p, boolean created) {
        return new PullRequest(p.number, prUrl(repo, p), p.state, p.merged, p.head, p.base,
                branchHead(repo, p.head).orElse(null), p.title, new ArrayList<>(p.labels), created);
    }

    private String prUrl(RepositoryRef repo, Pr p) {
        return webUrl + "/" + repo.fullName() + "/pull/" + p.number;
    }

    private List<Pr> prs(RepositoryRef repo) {
        return pulls.computeIfAbsent(repo.fullName(), k -> new ArrayList<>());
    }

    private Optional<Pr> find(RepositoryRef repo, int number) {
        return prs(repo).stream().filter(p -> p.number == number).findFirst();
    }

    private Pr openPr(RepositoryRef repo, int number) {
        Pr pr = find(repo, number).orElseThrow(() ->
                new IntegrationException("github", Kind.NOT_FOUND, 404, "PR #" + number + " not found", null));
        if (!"open".equals(pr.state)) {
            throw new IntegrationException("github", Kind.INVALID, 422, "PR #" + number + " is not open", null);
        }
        return pr;
    }

    Path repoDir(RepositoryRef repo) {
        return root.resolve(repo.owner()).resolve(repo.name() + ".git");
    }

    private Path ensureRepository(RepositoryRef repo) {
        Path dir = repoDir(repo);
        if (Files.isDirectory(dir.resolve("objects"))) {
            return dir;
        }
        try {
            Files.createDirectories(dir);
            try (Git git = Git.init().setBare(true).setDirectory(dir.toFile()).setInitialBranch(repo.baseBranch()).call();
                 ObjectInserter ins = git.getRepository().newObjectInserter()) {
                ObjectId blob = ins.insert(Constants.OBJ_BLOB,
                        ("# " + repo.name() + "\n\nFake repository created by AIDLC.\n").getBytes(StandardCharsets.UTF_8));
                TreeFormatter tree = new TreeFormatter();
                tree.append("README.md", FileMode.REGULAR_FILE, blob);
                CommitBuilder commit = new CommitBuilder();
                commit.setTreeId(ins.insert(tree));
                commit.setAuthor(GitWorkspace.BOT);
                commit.setCommitter(GitWorkspace.BOT);
                commit.setMessage("Initial commit");
                ObjectId id = ins.insert(commit);
                ins.flush();
                RefUpdate u = git.getRepository().updateRef(Constants.R_HEADS + repo.baseBranch());
                u.setNewObjectId(id);
                u.update();
            }
            return dir;
        } catch (IOException | GitAPIException e) {
            throw new IntegrationException("github", Kind.UNAVAILABLE, 0, "create fake repo " + dir + ": " + e.getMessage(), e);
        }
    }

    private Repository open(RepositoryRef repo) throws IOException {
        return new FileRepositoryBuilder().setGitDir(ensureRepository(repo).toFile()).setMustExist(true).build();
    }

    private Optional<String> ref(RepositoryRef repo, String name) {
        try (Repository r = open(repo)) {
            Ref ref = r.exactRef(name);
            return ref == null || ref.getObjectId() == null ? Optional.empty() : Optional.of(ref.getObjectId().getName());
        } catch (IOException e) {
            throw new IntegrationException("github", Kind.UNAVAILABLE, 0, "read ref " + name + ": " + e.getMessage(), e);
        }
    }
}
