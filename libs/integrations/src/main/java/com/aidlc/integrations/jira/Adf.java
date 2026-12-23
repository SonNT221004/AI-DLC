package com.aidlc.integrations.jira;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Văn bản thuần → Atlassian Document Format (Jira REST v3 bắt buộc ADF cho description). */
public final class Adf {

    private Adf() {
    }

    /** Đoạn cách nhau bằng dòng trống → paragraph; xuống dòng trong đoạn → hardBreak. */
    public static Map<String, Object> document(String text) {
        List<Object> paragraphs = new ArrayList<>();
        for (String block : (text == null ? "" : text).replace("\r\n", "\n").split("\n\\s*\n")) {
            if (block.isBlank()) {
                continue;
            }
            List<Object> inline = new ArrayList<>();
            String[] lines = block.strip().split("\n");
            for (int i = 0; i < lines.length; i++) {
                if (i > 0) {
                    inline.add(Map.of("type", "hardBreak"));
                }
                if (!lines[i].isEmpty()) {
                    inline.add(Map.of("type", "text", "text", lines[i]));
                }
            }
            paragraphs.add(Map.of("type", "paragraph", "content", inline));
        }
        return Map.of("type", "doc", "version", 1, "content", paragraphs);
    }
}
