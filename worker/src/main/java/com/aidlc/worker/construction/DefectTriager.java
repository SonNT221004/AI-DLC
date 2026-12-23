package com.aidlc.worker.construction;

import com.aidlc.contracts.report.Defect;
import com.aidlc.contracts.report.DefectTriage;
import com.aidlc.contracts.report.FixRoute;
import com.aidlc.contracts.report.TriageEntry;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Phân loại lỗi (FIX, tài liệu BDD). Hàm thuần, dùng được trong code workflow.
 *
 * <p>Mỗi lỗi đi theo tuyến của category ({@link com.aidlc.contracts.report.DefectCategory#routes()}).
 * Số lượt sửa đếm theo khóa lỗi; lượt thứ {@code maxAttempts + 1} của cùng một lỗi → BLOCKED.
 */
public final class DefectTriager {

    private DefectTriager() {
    }

    /** @param attempts số lượt đã sửa theo khóa lỗi, trước vòng này */
    public record Result(DefectTriage triage, Map<String, Integer> attempts) {
    }

    public static Result triage(int round, String commitSha, List<Defect> defects, Map<String, Integer> attempts,
            int maxAttempts) {
        Map<String, Integer> next = new LinkedHashMap<>(attempts);
        Set<String> seen = new LinkedHashSet<>();
        List<TriageEntry> entries = new ArrayList<>();
        List<String> blocked = new ArrayList<>();
        for (Defect d : defects) {
            if (!seen.add(d.key())) {
                continue;
            }
            int attempt = next.getOrDefault(d.key(), 0) + 1;
            next.put(d.key(), attempt);
            entries.add(new TriageEntry(d, d.category().routes(), attempt));
            if (attempt > maxAttempts) {
                blocked.add(d.key());
            }
        }
        return new Result(new DefectTriage(round, commitSha, entries, !blocked.isEmpty(), blocked), next);
    }

    /**
     * Tuyến sửa theo unit. Lỗi không gắn unit, hoặc gắn unit không tồn tại (lỗi tích hợp), áp cho mọi unit.
     * Kết quả theo thứ tự {@code unitIds}; unit không có lỗi không có mặt.
     */
    public static Map<String, Set<FixRoute>> routesByUnit(List<TriageEntry> entries, List<String> unitIds) {
        Map<String, Set<FixRoute>> byUnit = new LinkedHashMap<>();
        for (String u : unitIds) {
            for (TriageEntry e : entries) {
                String target = e.defect().unitId();
                if (target == null || !unitIds.contains(target) || target.equals(u)) {
                    byUnit.computeIfAbsent(u, k -> EnumSet.noneOf(FixRoute.class)).addAll(e.routes());
                }
            }
        }
        return byUnit;
    }

    /** Bước đầu tiên của pipeline unit cần chạy lại cho mỗi tuyến. */
    public static Set<String> entrySteps(Set<FixRoute> routes) {
        Set<String> steps = new LinkedHashSet<>();
        if (routes.contains(FixRoute.DESIGN)) {
            steps.add("3.1");
        }
        if (routes.contains(FixRoute.CODE)) {
            steps.add("3.5a");
        }
        if (routes.contains(FixRoute.TESTS)) {
            steps.add("3.5b");
        }
        return steps;
    }
}
