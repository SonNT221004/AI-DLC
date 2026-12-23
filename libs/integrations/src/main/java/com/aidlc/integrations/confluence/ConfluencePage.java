package com.aidlc.integrations.confluence;

/**
 * @param version     số version Confluence
 * @param url         link mở trang trên web
 * @param body        nội dung storage format (XHTML); null nếu không tải
 * @param contentSha  sha256 của Markdown nguồn do AIDLC ghi; null nếu trang không do AIDLC tạo
 * @param changed     lần upsert này có tạo/sửa trang không (luôn false với get/find)
 */
public record ConfluencePage(
        String id,
        String spaceKey,
        String title,
        int version,
        String url,
        String body,
        String contentSha,
        boolean changed) {

    public ConfluencePage withSha(String sha) {
        return new ConfluencePage(id, spaceKey, title, version, url, body, sha, changed);
    }
}
