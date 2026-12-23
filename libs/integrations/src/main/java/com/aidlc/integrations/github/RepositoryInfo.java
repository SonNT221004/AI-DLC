package com.aidlc.integrations.github;

/**
 * @param fullName      {@code owner/name}
 * @param defaultBranch branch mặc định của repo
 * @param htmlUrl       link repo trên web
 * @param empty         repo chưa có commit nào
 */
public record RepositoryInfo(String fullName, String defaultBranch, String htmlUrl, boolean privateRepo, boolean empty) {
}
