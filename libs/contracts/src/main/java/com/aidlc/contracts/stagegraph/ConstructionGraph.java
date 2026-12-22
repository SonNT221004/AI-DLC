package com.aidlc.contracts.stagegraph;

import static com.aidlc.contracts.support.Checks.orEmpty;

import java.util.List;

/**
 * Đồ thị pha Construction.
 *
 * @param perUnit  bước chạy cho từng unit (3.1, 3.2, 3.3, LOCK, 3.5a, 3.5b), quan hệ trước-sau qua {@code after}
 * @param once     bước chạy một lần sau khi mọi unit xong (3.6, GATE, FIX)
 */
public record ConstructionGraph(List<StageStep> perUnit, List<StageStep> once) {

    public ConstructionGraph {
        perUnit = orEmpty(perUnit);
        once = orEmpty(once);
    }
}
