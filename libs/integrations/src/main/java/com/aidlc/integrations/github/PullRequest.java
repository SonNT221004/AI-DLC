package com.aidlc.integrations.github;

import java.util.List;

/**
 * @param state   {@code open} | {@code closed}
 * @param created lần upsert này tạo PR mới
 */
public record PullRequest(int number, String url, String state, boolean merged, String head, String base,
                          String headSha, String title, List<String> labels, boolean created) {

    public PullRequest {
        labels = labels == null ? List.of() : List.copyOf(labels);
    }

    public boolean open() {
        return "open".equals(state);
    }
}
