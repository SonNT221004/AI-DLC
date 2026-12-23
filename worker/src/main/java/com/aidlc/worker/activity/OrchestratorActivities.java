package com.aidlc.worker.activity;

import com.aidlc.contracts.stagegraph.StageGraph;
import com.aidlc.contracts.workflow.ArtifactRef;
import io.temporal.activity.ActivityInterface;
import java.util.Map;

/** Việc tất định của orchestrator (không dùng LLM): đọc stage graph, giai đoạn 0, ghi audit/trạng thái. */
@ActivityInterface
public interface OrchestratorActivities {

    /** Đọc và kiểm tra {@code stage-graph.json}. Kết quả nằm trong history nên workflow chạy lại vẫn thấy đúng graph cũ. */
    StageGraph loadStageGraph();

    /** Chạy một bước CODE (0.1, 0.2, 0.3). */
    StepOutcome runCodeStep(StepRunInput input);

    /** Ghi lại {@code audit/audit.md} và {@code aidlc-state.md}; trả các ref mới (path → ref). */
    Map<String, ArtifactRef> recordProgress(ProgressInput input);
}
