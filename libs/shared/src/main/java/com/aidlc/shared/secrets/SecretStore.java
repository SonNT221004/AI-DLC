package com.aidlc.shared.secrets;

import java.util.Map;
import java.util.Optional;

/**
 * Kho bí mật (token OAuth, API key). DB nghiệp vụ chỉ giữ {@code path} làm tham chiếu.
 *
 * <p>Path là chuỗi tương đối dạng {@code orgs/<orgId>/connections/<provider>}; chỉ gồm
 * chữ, số, {@code - _ . /}, không có {@code ..}.
 */
public interface SecretStore {

    /** Ghi (ghi đè) toàn bộ dữ liệu tại path. */
    void put(String path, Map<String, String> data);

    Optional<Map<String, String>> get(String path);

    /** Xóa; không lỗi nếu path không tồn tại. */
    void delete(String path);

    /** Kiểm tra path hợp lệ; dùng chung cho mọi implementation. */
    static String validatePath(String path) {
        if (path == null || path.isBlank()
                || !path.matches("[A-Za-z0-9._\\-/]+")
                || path.startsWith("/") || path.endsWith("/")
                || path.contains("..") || path.contains("//")) {
            throw new IllegalArgumentException("invalid secret path: " + path);
        }
        return path;
    }
}
