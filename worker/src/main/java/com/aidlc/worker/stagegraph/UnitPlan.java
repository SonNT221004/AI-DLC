package com.aidlc.worker.stagegraph;

import static com.aidlc.contracts.support.Checks.orEmpty;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Nội dung {@code unit-of-work-dependency.json} (2.7): danh sách unit và đồ thị phụ thuộc.
 * Construction xây unit theo thứ tự của đồ thị này (không còn Delivery Planning, D4).
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record UnitPlan(List<UnitSpec> units) {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    public UnitPlan {
        units = orEmpty(units);
    }

    /** @throws IllegalArgumentException nếu JSON sai, không có unit, trùng id, phụ thuộc không tồn tại hoặc có vòng */
    public static UnitPlan parse(String json) {
        UnitPlan plan;
        try {
            plan = MAPPER.readValue(json, UnitPlan.class);
        } catch (IOException e) {
            throw new IllegalArgumentException("unit plan is not valid JSON: " + e.getMessage(), e);
        }
        plan.validate();
        return plan;
    }

    private void validate() {
        if (units.isEmpty()) {
            throw new IllegalArgumentException("unit plan has no units");
        }
        Set<String> ids = new HashSet<>();
        for (UnitSpec u : units) {
            if (!ids.add(u.id())) {
                throw new IllegalArgumentException("duplicate unit id: " + u.id());
            }
        }
        for (UnitSpec u : units) {
            for (String d : u.dependsOn()) {
                if (!ids.contains(d)) {
                    throw new IllegalArgumentException("unit " + u.id() + " depends on unknown unit " + d);
                }
                if (d.equals(u.id())) {
                    throw new IllegalArgumentException("unit " + u.id() + " depends on itself");
                }
            }
        }
        order();
    }

    /** Thứ tự topo; các unit ngang hàng giữ thứ tự khai báo. */
    public List<String> order() {
        List<String> ordered = new ArrayList<>();
        Set<String> done = new LinkedHashSet<>();
        while (ordered.size() < units.size()) {
            boolean progressed = false;
            for (UnitSpec u : units) {
                if (!done.contains(u.id()) && done.containsAll(u.dependsOn())) {
                    ordered.add(u.id());
                    done.add(u.id());
                    progressed = true;
                }
            }
            if (!progressed) {
                throw new IllegalArgumentException("cycle in unit dependencies among "
                        + units.stream().map(UnitSpec::id).filter(id -> !done.contains(id)).toList());
            }
        }
        return ordered;
    }
}
