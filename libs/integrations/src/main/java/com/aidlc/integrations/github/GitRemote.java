package com.aidlc.integrations.github;

/**
 * Remote git để clone/push.
 *
 * @param uri      {@code https://github.com/o/n.git} hoặc {@code file:///...} (fake)
 * @param username {@code x-access-token} với GitHub App user token; null nếu không cần xác thực
 * @param password token; null nếu không cần xác thực
 */
public record GitRemote(String uri, String username, String password) {

    public static GitRemote anonymous(String uri) {
        return new GitRemote(uri, null, null);
    }

    @Override
    public String toString() {
        return "GitRemote[uri=" + uri + ", username=" + username + ", password=" + (password == null ? null : "***") + "]";
    }
}
