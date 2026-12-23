package com.aidlc.worker.activity;

import static com.aidlc.contracts.support.Checks.notNull;
import static com.aidlc.contracts.support.Checks.orEmpty;

import com.aidlc.contracts.stagegraph.StageStep;
import com.aidlc.contracts.workflow.ArtifactRef;
import com.aidlc.contracts.workflow.JobInput;
import java.util.List;
import java.util.Map;

/**
 * Đầu vào chạy một bước (CODE hoặc AGENT).
 *
 * @param job        đầu vào job
 * @param step       định nghĩa bước
 * @param unitId     unit hoặc null
 * @param workspace  phiên bản mới nhất của mọi file trong workspace (path → ref); nội dung ở object store
 * @param facts      biến điều kiện hiện có (project.*, flags.*, workspace.*, units.*)
 * @param techStack  tech stack code sản phẩm (sau 0.2)
 * @param feedback   góp ý cần xử lý ở lượt này
 * @param revision   lần chạy thứ mấy của bước (0 = lần đầu)
 * @param inputAliases tên file đầu vào trong tài liệu → file thực tế ({@code StageGraph.inputAliases})
 */
public record StepRunInput(
        JobInput job,
        StageStep step,
        String unitId,
        Map<String, ArtifactRef> workspace,
        Map<String, Object> facts,
        Map<String, String> techStack,
        List<String> feedback,
        int revision,
        Map<String, String> inputAliases) {

    public StepRunInput {
        notNull(job, "job");
        notNull(step, "step");
        workspace = orEmpty(workspace);
        facts = orEmpty(facts);
        techStack = orEmpty(techStack);
        feedback = orEmpty(feedback);
        inputAliases = orEmpty(inputAliases);
    }
}
