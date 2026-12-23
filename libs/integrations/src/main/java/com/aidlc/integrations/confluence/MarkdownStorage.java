package com.aidlc.integrations.confluence;

import java.util.List;
import org.commonmark.Extension;
import org.commonmark.ext.gfm.tables.TablesExtension;
import org.commonmark.parser.Parser;
import org.commonmark.renderer.html.HtmlRenderer;

/**
 * Markdown → Confluence storage format (XHTML). HTML thô trong Markdown bị escape để kết quả luôn là
 * XHTML hợp lệ; bảng GFM được hỗ trợ.
 */
public final class MarkdownStorage {

    private static final List<Extension> EXTENSIONS = List.of(TablesExtension.create());
    private static final Parser PARSER = Parser.builder().extensions(EXTENSIONS).build();
    private static final HtmlRenderer RENDERER = HtmlRenderer.builder()
            .extensions(EXTENSIONS)
            .escapeHtml(true)
            .build();

    private MarkdownStorage() {
    }

    public static String toStorage(String markdown) {
        return RENDERER.render(PARSER.parse(markdown == null ? "" : markdown)).strip();
    }
}
