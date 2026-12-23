package com.aidlc.agent;

import static com.aidlc.contracts.support.Checks.notBlank;
import static com.aidlc.contracts.support.Checks.notNull;
import static com.aidlc.contracts.support.Checks.orEmpty;

import com.aidlc.contracts.stagegraph.StageStep;
import com.aidlc.contracts.workflow.ProjectProfile;
import java.util.List;
import java.util.Map;

/**
 * Yêu cầu chạy một bước.
 *
 * @param jobId      job
 * @param orgId      org
 * @param projectId  dự án
 * @param step       định nghĩa bước trong stage graph (lead, participants, inputs, outputs, skill)
 * @param unitId     unit (Construction per-unit) hoặc null
 * @param intent     ý định người dùng nhập
 * @param profile    đặc điểm dự án
 * @param techStack  tech stack của code sản phẩm (0.2 phát hiện hoặc mặc định), ví dụ {@code be.language}
 * @param facts      biến điều kiện hiện có (ví dụ {@code workspace.type}, {@code units.count})
 * @param feedback   góp ý của con người cần xử lý ở lượt này (rỗng = lần chạy đầu)
 * @param revision   lần chạy thứ mấy của bước (0 = lần đầu)
 * @param outputs    đường dẫn output phải ghi (đã thay {@code <unit-id>})
 */
public record AgentRequest(
        String jobId,
        String orgId,
        String projectId,
        StageStep step,
        String unitId,
        String intent,
        ProjectProfile profile,
        Map<String, String> techStack,
        Map<String, Object> facts,
        List<String> feedback,
        int revision,
        List<String> outputs) {

    public AgentRequest {
        notBlank(jobId, "jobId");
        notNull(step, "step");
        techStack = orEmpty(techStack);
        facts = orEmpty(facts);
        feedback = orEmpty(feedback);
        outputs = outputs == null ? step.outputsFor(unitId) : List.copyOf(outputs);
    }
}
