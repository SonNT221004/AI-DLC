package com.aidlc.contracts.stagegraph;

import static com.aidlc.contracts.support.Checks.notNull;
import static com.aidlc.contracts.support.Checks.orEmpty;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Nội dung {@code skills/stage-graph.json}: thứ tự bước, điều kiện chạy, input/output.
 * Workflow đọc file này nên thêm/bỏ bước không phải sửa code workflow.
 *
 * @param version               version của định dạng file
 * @param inputAliases          tên file đầu vào dùng trong tài liệu → file thực tế do bước trước sinh ra
 *                              (ví dụ {@code inception/requirements/user-stories.md → inception/stories.md})
 * @param requirementGathering  giai đoạn 0, 1, 2 (chạy tuần tự theo {@code after})
 * @param construction          pha Construction
 */
public record StageGraph(
        int version,
        Map<String, String> inputAliases,
        List<StageStep> requirementGathering,
        ConstructionGraph construction) {

    public StageGraph {
        inputAliases = orEmpty(inputAliases);
        requirementGathering = orEmpty(requirementGathering);
        notNull(construction, "construction");
    }

    /** Mọi bước theo thứ tự khai báo: RG, Construction per-unit, Construction once. */
    public List<StageStep> allSteps() {
        List<StageStep> all = new ArrayList<>(requirementGathering);
        all.addAll(construction.perUnit());
        all.addAll(construction.once());
        return List.copyOf(all);
    }

    public Optional<StageStep> step(String id) {
        return allSteps().stream().filter(s -> s.id().equals(id)).findFirst();
    }

    /** Đổi một tên file đầu vào sang file thực tế nếu có alias. */
    public String resolveInput(String path) {
        return inputAliases.getOrDefault(path, path);
    }
}
