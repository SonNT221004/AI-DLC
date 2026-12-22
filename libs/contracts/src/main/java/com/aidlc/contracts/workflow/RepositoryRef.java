package com.aidlc.contracts.workflow;

import static com.aidlc.contracts.support.Checks.notBlank;

/** Repo GitHub của dự án. */
public record RepositoryRef(String owner, String name, String baseBranch) {

    public RepositoryRef {
        notBlank(owner, "owner");
        notBlank(name, "name");
        baseBranch = baseBranch == null || baseBranch.isBlank() ? "main" : baseBranch;
    }

    public String fullName() {
        return owner + "/" + name;
    }

    /** Branch làm việc của job; mọi unit commit lên đây, mở một PR. */
    public static String jobBranch(String jobId) {
        return "aidlc/" + jobId;
    }
}
