package com.aidlc.worker.activity;

import static com.aidlc.contracts.support.Checks.orEmpty;

import com.aidlc.contracts.workflow.ArtifactRef;
import com.aidlc.worker.stagegraph.UnitSpec;
import java.util.List;
import java.util.Map;

/**
 * Kết quả một bước.
 *
 * @param outputs    phiên bản file đầu ra (giữ nguyên ref cũ nếu nội dung không đổi)
 * @param facts      biến điều kiện mới (ví dụ {@code workspace.hasCode} sau 0.2, {@code units.count} sau 2.7)
 * @param techStack  tech stack phát hiện được (0.2); rỗng = không đổi
 * @param units      danh sách unit nếu bước sinh {@code unit-of-work-dependency.json}; rỗng nếu không
 * @param summary    tóm tắt cho lịch sử
 */
public record StepOutcome(
        List<ArtifactRef> outputs,
        Map<String, Object> facts,
        Map<String, String> techStack,
        List<UnitSpec> units,
        String summary) {

    public StepOutcome {
        outputs = orEmpty(outputs);
        facts = orEmpty(facts);
        techStack = orEmpty(techStack);
        units = orEmpty(units);
    }
}
