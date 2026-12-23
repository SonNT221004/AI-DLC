package com.aidlc.worker.construction;

import java.util.List;
import java.util.Map;
import java.util.TreeSet;

/**
 * Ranh giới ghi file của từng bước Construction (tài liệu BDD): QA ở 3.5b không ghi mã nguồn nghiệp vụ.
 * Kiểm tra trước cả danh sách output khai báo, để lỗi nói rõ là vi phạm ranh giới.
 */
public final class ScopeGuard {

    /** Bước → tiền tố đường dẫn bước đó không được ghi. */
    static final Map<String, List<String>> FORBIDDEN = Map.of(
            "3.5b", List.of("backend/", "frontend/"));

    private ScopeGuard() {
    }

    /** @throws ScopeViolation nếu bước ghi vào vùng cấm */
    public static void assertNoWritesOutsideScope(String stepId, Iterable<String> writtenPaths) {
        List<String> forbidden = FORBIDDEN.getOrDefault(stepId, List.of());
        TreeSet<String> bad = new TreeSet<>();
        for (String p : writtenPaths) {
            if (forbidden.stream().anyMatch(p::startsWith)) {
                bad.add(p);
            }
        }
        if (!bad.isEmpty()) {
            throw new ScopeViolation("step " + stepId + " must not write " + forbidden + " but wrote " + bad);
        }
    }

    public static final class ScopeViolation extends RuntimeException {
        ScopeViolation(String message) {
            super(message);
        }
    }
}
