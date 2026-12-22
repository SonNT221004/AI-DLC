package com.aidlc.contracts.report;

import static com.aidlc.contracts.support.Checks.notNull;

import java.util.Set;

/**
 * Một dòng trong {@code defect-triage.json}.
 *
 * @param defect   lỗi
 * @param routes   tuyến sửa
 * @param attempt  lượt sửa thứ mấy cho cùng khóa lỗi (1..)
 */
public record TriageEntry(Defect defect, Set<FixRoute> routes, int attempt) {

    public TriageEntry {
        notNull(defect, "defect");
        routes = routes == null ? Set.of() : Set.copyOf(routes);
        if (routes.isEmpty()) {
            throw new IllegalArgumentException("routes must not be empty");
        }
        if (attempt < 1) {
            throw new IllegalArgumentException("attempt must be >= 1");
        }
    }
}
