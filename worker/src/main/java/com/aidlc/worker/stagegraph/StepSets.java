package com.aidlc.worker.stagegraph;

import com.aidlc.contracts.stagegraph.StageStep;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** Tập bước theo quan hệ {@code after}. Hàm thuần, dùng được trong code workflow. */
public final class StepSets {

    private StepSets() {
    }

    /**
     * {@code entries} cùng mọi bước nằm sau chúng (trực tiếp hoặc gián tiếp) theo {@code after},
     * theo thứ tự trong {@code steps}. Dùng khi chạy lại pipeline unit từ một bước (FIX, review PR).
     */
    public static List<String> withDescendants(List<StageStep> steps, Set<String> entries) {
        Set<String> selected = new LinkedHashSet<>(entries);
        boolean grew = true;
        while (grew) {
            grew = false;
            for (StageStep s : steps) {
                if (!selected.contains(s.id()) && s.after().stream().anyMatch(selected::contains)) {
                    selected.add(s.id());
                    grew = true;
                }
            }
        }
        return steps.stream().map(StageStep::id).filter(selected::contains).toList();
    }
}
