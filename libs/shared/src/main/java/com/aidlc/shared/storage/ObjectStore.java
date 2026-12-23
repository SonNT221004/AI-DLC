package com.aidlc.shared.storage;

import java.util.List;
import java.util.Optional;

/**
 * Kho object (file đầu ra của agent, workspace của job). Key là đường dẫn dạng {@code a/b/c.md},
 * không bắt đầu bằng {@code /}, không chứa {@code ..}.
 *
 * <p>Bản thật dùng S3 API (local: SeaweedFS; production: MinIO/S3); có bản file và bộ nhớ cho dev/test.
 */
public interface ObjectStore {

    /** Ghi đè nếu key đã có. */
    void put(String key, byte[] content, String contentType);

    Optional<byte[]> get(String key);

    /** Các key bắt đầu bằng {@code prefix}, sắp theo thứ tự chữ cái. */
    List<String> list(String prefix);

    /** Kiểm tra key hợp lệ; trả lại key. */
    static String checkKey(String key) {
        if (key == null || key.isBlank() || key.startsWith("/") || key.contains("\\")) {
            throw new IllegalArgumentException("invalid object key: " + key);
        }
        for (String segment : key.split("/", -1)) {
            if (segment.isEmpty() || segment.equals(".") || segment.equals("..")) {
                throw new IllegalArgumentException("invalid object key: " + key);
            }
        }
        return key;
    }
}
