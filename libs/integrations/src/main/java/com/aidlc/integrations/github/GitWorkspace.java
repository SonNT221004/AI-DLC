package com.aidlc.integrations.github;

import com.aidlc.integrations.IntegrationException;
import com.aidlc.integrations.IntegrationException.Kind;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import org.eclipse.jgit.api.Git;
import org.eclipse.jgit.api.errors.GitAPIException;
import org.eclipse.jgit.api.errors.TransportException;
import org.eclipse.jgit.lib.Constants;
import org.eclipse.jgit.lib.ObjectId;
import org.eclipse.jgit.lib.PersonIdent;
import org.eclipse.jgit.lib.RefUpdate;
import org.eclipse.jgit.transport.CredentialsProvider;
import org.eclipse.jgit.transport.PushResult;
import org.eclipse.jgit.transport.RefSpec;
import org.eclipse.jgit.transport.RemoteRefUpdate;
import org.eclipse.jgit.transport.UsernamePasswordCredentialsProvider;

/**
 * Bản clone làm việc của một branch, dùng JGit (không cần git cài trên máy).
 *
 * <p>Mỗi activity clone mới vào thư mục trống: activity có thể chạy trên worker khác, nên không giữ
 * trạng thái cục bộ giữa các lần. Branch chưa có trên remote → tạo từ base; repo rỗng → branch mồ côi.
 */
public final class GitWorkspace implements AutoCloseable {

    public static final PersonIdent BOT = new PersonIdent("AIDLC Bot", "aidlc-bot@users.noreply.github.com");
    private static final String SYSTEM = "git";

    private final Git git;
    private final String branch;
    private final CredentialsProvider credentials;

    private GitWorkspace(Git git, String branch, CredentialsProvider credentials) {
        this.git = git;
        this.branch = branch;
        this.credentials = credentials;
    }

    /**
     * Clone {@code remote} vào {@code dir} (phải chưa tồn tại hoặc trống) và checkout {@code branch}.
     *
     * @param baseBranch nhánh gốc khi {@code branch} chưa có trên remote
     */
    public static GitWorkspace checkout(GitRemote remote, String branch, String baseBranch, Path dir) {
        try {
            if (Files.exists(dir)) {
                try (var entries = Files.list(dir)) {
                    if (entries.findAny().isPresent()) {
                        throw new IllegalArgumentException("workspace directory is not empty: " + dir);
                    }
                }
            }
            CredentialsProvider creds = remote.username() == null ? null
                    : new UsernamePasswordCredentialsProvider(remote.username(), remote.password());
            Git git = Git.cloneRepository()
                    .setURI(remote.uri())
                    .setDirectory(dir.toFile())
                    .setCredentialsProvider(creds)
                    .setNoCheckout(true)
                    .call();
            var repo = git.getRepository();
            if (repo.findRef(Constants.R_HEADS + branch) != null) {
                // Clone đã tạo sẵn branch local cho nhánh mặc định của remote.
                git.checkout().setName(branch).call();
            } else if (repo.findRef(Constants.R_REMOTES + "origin/" + branch) != null) {
                git.checkout().setCreateBranch(true).setName(branch).setStartPoint("origin/" + branch).call();
            } else if (repo.findRef(Constants.R_REMOTES + "origin/" + baseBranch) != null) {
                git.checkout().setCreateBranch(true).setName(branch).setStartPoint("origin/" + baseBranch).call();
            } else {
                // Repo rỗng: HEAD trỏ vào branch chưa có commit; commit đầu tiên sẽ tạo branch.
                RefUpdate head = repo.getRefDatabase().newUpdate(Constants.HEAD, false);
                head.link(Constants.R_HEADS + branch);
            }
            return new GitWorkspace(git, branch, creds);
        } catch (TransportException e) {
            throw transport("clone " + remote.uri(), e);
        } catch (GitAPIException | IOException e) {
            throw new IntegrationException(SYSTEM, Kind.UNAVAILABLE, 0, "clone " + remote.uri() + ": " + e.getMessage(), e);
        }
    }

    public Path dir() {
        return git.getRepository().getWorkTree().toPath();
    }

    public String branch() {
        return branch;
    }

    /** sha HEAD, empty nếu chưa có commit. */
    public Optional<String> head() {
        try {
            ObjectId id = git.getRepository().resolve(Constants.HEAD);
            return Optional.ofNullable(id).map(ObjectId::getName);
        } catch (IOException e) {
            throw new IntegrationException(SYSTEM, Kind.UNAVAILABLE, 0, "resolve HEAD: " + e.getMessage(), e);
        }
    }

    /** Thêm mọi thay đổi (cả xóa file) và commit. Không có gì thay đổi → empty, không tạo commit rỗng. */
    public Optional<String> commitAll(String message, PersonIdent author) {
        try {
            git.add().addFilepattern(".").call();
            git.add().setUpdate(true).addFilepattern(".").call();
            if (!git.status().call().hasUncommittedChanges()) {
                return Optional.empty();
            }
            var commit = git.commit().setMessage(message).setAuthor(author).setCommitter(author).call();
            return Optional.of(commit.getName());
        } catch (GitAPIException e) {
            throw new IntegrationException(SYSTEM, Kind.INVALID, 0, "commit: " + e.getMessage(), e);
        }
    }

    /** Push branch lên origin (không force). Remote đã có commit mới hơn → CONFLICT. */
    public void push() {
        try {
            Iterable<PushResult> results = git.push()
                    .setRemote("origin")
                    .setRefSpecs(new RefSpec(Constants.R_HEADS + branch + ":" + Constants.R_HEADS + branch))
                    .setCredentialsProvider(credentials)
                    .call();
            for (PushResult r : results) {
                for (RemoteRefUpdate u : r.getRemoteUpdates()) {
                    switch (u.getStatus()) {
                        case OK, UP_TO_DATE -> {
                        }
                        case REJECTED_NONFASTFORWARD, REJECTED_REMOTE_CHANGED -> throw new IntegrationException(SYSTEM,
                                Kind.CONFLICT, "push " + branch + " rejected: remote has newer commits");
                        default -> throw new IntegrationException(SYSTEM, Kind.INVALID,
                                "push " + branch + " failed: " + u.getStatus() + (u.getMessage() == null ? "" : " " + u.getMessage()));
                    }
                }
            }
        } catch (TransportException e) {
            throw transport("push " + branch, e);
        } catch (GitAPIException e) {
            throw new IntegrationException(SYSTEM, Kind.UNAVAILABLE, 0, "push " + branch + ": " + e.getMessage(), e);
        }
    }

    private static IntegrationException transport(String op, TransportException e) {
        String msg = String.valueOf(e.getMessage());
        Kind kind = msg.contains("not authorized") || msg.contains("Authentication is required") ? Kind.UNAUTHORIZED
                : msg.contains("not found") ? Kind.NOT_FOUND : Kind.UNAVAILABLE;
        return new IntegrationException(SYSTEM, kind, 0, op + ": " + msg, e);
    }

    @Override
    public void close() {
        git.close();
    }
}
