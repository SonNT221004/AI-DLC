package com.aidlc.integrations.github;

import com.aidlc.contracts.workflow.RepositoryRef;
import java.util.Optional;

/**
 * GitHub của org. Không có thao tác merge: PR chỉ do con người merge (D-M2.6). Code được đẩy lên
 * bằng {@link GitWorkspace} qua {@link #remote(RepositoryRef)}.
 */
public interface GitHubClient {

    RepositoryInfo getRepository(RepositoryRef repo);

    /** sha đầu branch, hoặc empty nếu branch chưa có. */
    Optional<String> branchHead(RepositoryRef repo, String branch);

    /** PR đang mở có head = {@code branch}. */
    Optional<PullRequest> findOpenPullRequest(RepositoryRef repo, String branch);

    Optional<PullRequest> getPullRequest(RepositoryRef repo, int number);

    /** Một PR cho mỗi branch: chưa có thì tạo, có rồi thì cập nhật title/body và thêm label. */
    PullRequest upsertPullRequest(PullRequestUpsert request);

    /** Tag nhẹ {@code refs/tags/<name>} trỏ vào {@code sha}. Đã có cùng sha → không làm gì; khác sha → CONFLICT. */
    void createTag(RepositoryRef repo, String name, String sha);

    /** Địa chỉ + thông tin xác thực để clone/push bằng JGit. */
    GitRemote remote(RepositoryRef repo);
}
