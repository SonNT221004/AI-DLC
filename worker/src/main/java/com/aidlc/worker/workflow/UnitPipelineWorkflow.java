package com.aidlc.worker.workflow;

import com.aidlc.contracts.stagegraph.StageStep;
import com.aidlc.contracts.workflow.ArtifactRef;
import com.aidlc.contracts.workflow.JobInput;
import com.aidlc.worker.activity.ProgressInput;
import com.aidlc.worker.stagegraph.UnitSpec;
import io.temporal.workflow.WorkflowInterface;
import io.temporal.workflow.WorkflowMethod;
import java.util.List;
import java.util.Map;

/**
 * Pipeline Construction của một unit (workflow con của job): 3.1 ‖ (3.2 → 3.3) → LOCK → 3.5a ‖ 3.5b → COMMIT,
 * theo {@code after} trong {@code construction.perUnit} của stage graph.
 *
 * <p>Chạy lại một phần (FIX, review PR): {@code entrySteps} cùng các bước phía sau theo {@code after};
 * bước khác giữ kết quả cũ.
 */
@WorkflowInterface
public interface UnitPipelineWorkflow {

    String WORKFLOW_TYPE = "AidlcUnitPipeline";

    @WorkflowMethod(name = WORKFLOW_TYPE)
    Result run(Input input);

    /**
     * @param steps        {@code construction.perUnit}
     * @param entrySteps   bước bắt đầu chạy lại; rỗng = chạy toàn bộ
     * @param workspace    phiên bản mới nhất của mọi file của job
     * @param runs         số lần đã chạy theo bước của unit này (cho {@code revision} của agent)
     * @param lockVersion  phiên bản khóa hiện tại (0 = chưa khóa)
     * @param jiraTask     key task Jira của unit hoặc null
     * @param round        lần chạy pipeline của unit (1..), dùng trong commit message
     */
    record Input(JobInput job, UnitSpec unit, List<StageStep> steps, Map<String, String> inputAliases,
            List<String> entrySteps, List<ArtifactRef> workspace, Map<String, Object> facts, Map<String, String> techStack,
            List<String> feedback, Map<String, Integer> runs, int lockVersion, String jiraTask, int round) {
    }

    /**
     * @param outputs    file mới hoặc đổi phiên bản trong lần chạy này
     * @param techStack  tech stack 3.2 chốt (rỗng nếu 3.2 không chạy)
     * @param completed  bước đã chạy trong lần này
     * @param skipped    bước bị bỏ theo điều kiện
     * @param stale      kết quả cũ bị hủy khi khóa lên bản mới
     */
    record Result(String unitId, List<ArtifactRef> outputs, int lockVersion, String commitSha, Map<String, String> techStack,
            List<String> completed, List<String> skipped, Map<String, Integer> runs, List<String> stale,
            List<ProgressInput.AuditEntry> audit) {
    }
}
