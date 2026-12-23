package com.aidlc.integrations.github;

import static com.aidlc.contracts.support.Checks.notBlank;
import static com.aidlc.contracts.support.Checks.notNull;

import com.aidlc.contracts.workflow.RepositoryRef;
import java.util.List;

/**
 * @param head   branch làm việc ({@code aidlc/<jobId>})
 * @param base   branch đích; null → {@link RepositoryRef#baseBranch()}
 * @param labels label thêm vào PR (không gỡ label có sẵn)
 */
public record PullRequestUpsert(RepositoryRef repo, String head, String base, String title, String body, List<String> labels) {

    public PullRequestUpsert {
        notNull(repo, "repo");
        notBlank(head, "head");
        notBlank(title, "title");
        base = base == null || base.isBlank() ? repo.baseBranch() : base;
        body = body == null ? "" : body;
        labels = labels == null ? List.of() : List.copyOf(labels);
    }
}
