package com.aidlc.worker.stagegraph;

import static com.aidlc.contracts.support.Checks.notBlank;
import static com.aidlc.contracts.support.Checks.orEmpty;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.util.List;

/**
 * Một unit trong {@code unit-of-work-dependency.json}.
 *
 * @param id         id ổn định (khóa idempotency Jira task: {@code <jobId>:<id>})
 * @param name       tên hiển thị
 * @param dependsOn  unit phải xây xong trước
 * @param stories    story thuộc unit
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record UnitSpec(String id, String name, List<String> dependsOn, List<String> stories) {

    public UnitSpec {
        notBlank(id, "unit id");
        if (!id.matches("[A-Za-z0-9._-]+")) {
            throw new IllegalArgumentException("unit id must match [A-Za-z0-9._-]+: " + id);
        }
        name = name == null || name.isBlank() ? id : name;
        dependsOn = orEmpty(dependsOn);
        stories = orEmpty(stories);
    }
}
