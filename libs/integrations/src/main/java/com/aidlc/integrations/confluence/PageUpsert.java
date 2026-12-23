package com.aidlc.integrations.confluence;

import static com.aidlc.contracts.support.Checks.notBlank;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/**
 * @param spaceKey  space Confluence của project
 * @param title     title trang, cũng là khóa idempotent trong space
 * @param markdown  nội dung tài liệu (Markdown do agent sinh), được đổi sang storage format
 * @param parentId  trang cha hoặc null
 */
public record PageUpsert(String spaceKey, String title, String markdown, String parentId) {

    public PageUpsert {
        notBlank(spaceKey, "spaceKey");
        notBlank(title, "title");
        markdown = markdown == null ? "" : markdown;
        if (title.length() > 255) {
            throw new IllegalArgumentException("title longer than 255 characters");
        }
    }

    public String contentSha() {
        return sha256(markdown);
    }

    static String sha256(String text) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
