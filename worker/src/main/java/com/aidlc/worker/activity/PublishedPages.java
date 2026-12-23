package com.aidlc.worker.activity;

import static com.aidlc.contracts.support.Checks.orEmpty;

import java.util.Map;

/**
 * @param pages   path tài liệu → URL trang; key {@value #INDEX} là trang gốc của job
 * @param changed số trang được tạo/sửa ở lần này
 */
public record PublishedPages(Map<String, String> pages, int changed) {

    public static final String INDEX = "index";

    public PublishedPages {
        pages = orEmpty(pages);
    }
}
