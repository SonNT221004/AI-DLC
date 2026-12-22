package com.aidlc.contracts.stagegraph;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Kiểm tra và sắp thứ tự stage graph. Hàm thuần, tất định (dùng được trong code workflow).
 */
public final class StageGraphs {

    private StageGraphs() {
    }

    /**
     * Kiểm tra cấu trúc graph. Trả về danh sách lỗi; rỗng = hợp lệ.
     *
     * <ul>
     *   <li>id bước duy nhất trên toàn graph</li>
     *   <li>{@code after} chỉ tham chiếu bước trong cùng nhóm, không có vòng</li>
     *   <li>bước AGENT có skill và ít nhất một output; bước CODE do orchestrator chạy, không có skill</li>
     *   <li>scope khớp nhóm: RG và Construction once là JOB, Construction per-unit là PER_UNIT</li>
     * </ul>
     */
    public static List<String> validate(StageGraph graph) {
        List<String> errors = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (StageStep step : graph.allSteps()) {
            if (!seen.add(step.id())) {
                errors.add("duplicate step id: " + step.id());
            }
            if (step.kind() == StepKind.AGENT) {
                if (step.skill() == null || step.skill().isBlank()) {
                    errors.add("agent step " + step.id() + " has no skill");
                }
                if (step.outputs().isEmpty()) {
                    errors.add("agent step " + step.id() + " has no outputs");
                }
                if (StageStep.ORCHESTRATOR.equals(step.lead())) {
                    errors.add("agent step " + step.id() + " cannot be led by the orchestrator");
                }
            } else {
                if (!StageStep.ORCHESTRATOR.equals(step.lead())) {
                    errors.add("code step " + step.id() + " must be led by the orchestrator");
                }
                if (step.skill() != null) {
                    errors.add("code step " + step.id() + " must not have a skill");
                }
            }
        }
        checkGroup("requirementGathering", graph.requirementGathering(), StepScope.JOB, errors);
        checkGroup("construction.perUnit", graph.construction().perUnit(), StepScope.PER_UNIT, errors);
        checkGroup("construction.once", graph.construction().once(), StepScope.JOB, errors);
        return List.copyOf(errors);
    }

    private static void checkGroup(String name, List<StageStep> steps, StepScope expectedScope, List<String> errors) {
        int errorsBefore = errors.size();
        Set<String> ids = new HashSet<>();
        steps.forEach(s -> ids.add(s.id()));
        for (StageStep step : steps) {
            if (step.scope() != expectedScope) {
                errors.add(name + ": step " + step.id() + " must have scope " + expectedScope);
            }
            for (String dep : step.after()) {
                if (!ids.contains(dep)) {
                    errors.add(name + ": step " + step.id() + " depends on unknown step " + dep);
                }
                if (dep.equals(step.id())) {
                    errors.add(name + ": step " + step.id() + " depends on itself");
                }
            }
        }
        // Chỉ dò vòng khi nhóm này không có tham chiếu hỏng (topologicalOrder sẽ ném lỗi khác).
        if (errors.size() == errorsBefore) {
            try {
                topologicalOrder(steps);
            } catch (IllegalArgumentException e) {
                errors.add(name + ": " + e.getMessage());
            }
        }
    }

    /**
     * Thứ tự chạy theo {@code after}; các bước ngang hàng giữ thứ tự khai báo (ổn định, tất định).
     *
     * @throws IllegalArgumentException nếu có vòng hoặc tham chiếu không tồn tại
     */
    public static List<StageStep> topologicalOrder(List<StageStep> steps) {
        Map<String, StageStep> byId = new HashMap<>();
        for (StageStep s : steps) {
            byId.put(s.id(), s);
        }
        for (StageStep s : steps) {
            for (String dep : s.after()) {
                if (!byId.containsKey(dep)) {
                    throw new IllegalArgumentException("step " + s.id() + " depends on unknown step " + dep);
                }
            }
        }
        List<StageStep> ordered = new ArrayList<>();
        Set<String> done = new LinkedHashSet<>();
        while (ordered.size() < steps.size()) {
            boolean progressed = false;
            for (StageStep s : steps) {
                if (!done.contains(s.id()) && done.containsAll(s.after())) {
                    ordered.add(s);
                    done.add(s.id());
                    progressed = true;
                }
            }
            if (!progressed) {
                List<String> stuck = steps.stream().map(StageStep::id).filter(id -> !done.contains(id)).toList();
                throw new IllegalArgumentException("cycle detected among steps " + stuck);
            }
        }
        return List.copyOf(ordered);
    }

    /**
     * Các bước phía sau (trực tiếp hoặc gián tiếp) dùng output của {@code changed}, theo quan hệ file:
     * bước B phụ thuộc bước A nếu một input của B (sau khi giải alias) là output của A.
     * Dùng khi góp ý tài liệu: sửa bước A thì chạy lại A và mọi bước phía sau phụ thuộc A.
     *
     * @return {@code changed} cùng các bước phụ thuộc, theo thứ tự trong {@code steps}
     */
    public static List<String> downstreamOf(StageGraph graph, List<StageStep> steps, Set<String> changed) {
        Map<String, String> producer = new HashMap<>();
        for (StageStep s : steps) {
            for (String out : s.outputs()) {
                producer.putIfAbsent(out, s.id());
            }
        }
        Set<String> affected = new LinkedHashSet<>(changed);
        boolean grew = true;
        while (grew) {
            grew = false;
            for (StageStep s : steps) {
                if (affected.contains(s.id())) {
                    continue;
                }
                for (String in : s.inputs()) {
                    String p = producer.get(graph.resolveInput(in));
                    if (p != null && affected.contains(p)) {
                        affected.add(s.id());
                        grew = true;
                        break;
                    }
                }
            }
        }
        return steps.stream().map(StageStep::id).filter(affected::contains).toList();
    }
}
