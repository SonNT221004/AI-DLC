package com.aidlc.contracts.workflow;

import static com.aidlc.contracts.support.Checks.notNull;

/**
 * Giá trị trả về khi workflow kết thúc.
 *
 * @param finalState   một trong các trạng thái terminal
 * @param links        link cuối cùng (Confluence, Jira, PR)
 * @param releaseTag   tag gắn trên commit được duyệt (chỉ khi COMPLETED)
 * @param reason       lý do (cancel / fail / abandon) hoặc null
 */
public record JobResult(JobState finalState, JobLinks links, String releaseTag, String reason) {

    public JobResult {
        notNull(finalState, "finalState");
        if (!finalState.isTerminal()) {
            throw new IllegalArgumentException("finalState must be terminal: " + finalState);
        }
        links = links == null ? JobLinks.empty() : links;
    }
}
