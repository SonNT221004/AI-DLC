package com.aidlc.contracts.workflow;

import static com.aidlc.contracts.support.Checks.orEmpty;

import java.util.Map;

/**
 * Link ra external services của job; dùng trong query status và payload event.
 *
 * @param confluencePages  tên tài liệu → URL trang Confluence
 * @param jiraEpic         key epic Jira (ví dụ {@code AIDLC-12}) hoặc null
 * @param jiraTasks        unitId → key task Jira
 * @param branch           branch làm việc trên GitHub hoặc null
 * @param pullRequestUrl   URL Pull Request hoặc null
 */
public record JobLinks(
        Map<String, String> confluencePages,
        String jiraEpic,
        Map<String, String> jiraTasks,
        String branch,
        String pullRequestUrl) {

    public JobLinks {
        confluencePages = orEmpty(confluencePages);
        jiraTasks = orEmpty(jiraTasks);
    }

    public static JobLinks empty() {
        return new JobLinks(null, null, null, null, null);
    }

    public JobLinks withConfluencePages(Map<String, String> pages) {
        return new JobLinks(pages, jiraEpic, jiraTasks, branch, pullRequestUrl);
    }

    public JobLinks withJira(String epic, Map<String, String> tasks) {
        return new JobLinks(confluencePages, epic, tasks, branch, pullRequestUrl);
    }

    public JobLinks withPullRequest(String newBranch, String prUrl) {
        return new JobLinks(confluencePages, jiraEpic, jiraTasks, newBranch, prUrl);
    }
}
