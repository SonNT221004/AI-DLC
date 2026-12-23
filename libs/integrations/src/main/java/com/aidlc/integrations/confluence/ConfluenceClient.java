package com.aidlc.integrations.confluence;

import java.util.Optional;

/**
 * Confluence của org. Khóa idempotent của trang là (space, title): Confluence không cho hai trang
 * cùng title trong một space, nên upsert lặp lại (activity retry) không tạo trang trùng.
 */
public interface ConfluenceClient {

    Optional<ConfluencePage> getPage(String pageId);

    /** Tìm trang theo title chính xác trong space; có kèm nội dung (storage format). */
    Optional<ConfluencePage> findPage(String spaceKey, String title);

    /**
     * Tạo hoặc cập nhật trang. Nội dung không đổi (so theo sha256 của Markdown) → không tạo version mới,
     * {@link ConfluencePage#changed()} = false.
     */
    ConfluencePage upsertPage(PageUpsert request);
}
