package com.aidlc.contracts.workflow;

import static com.aidlc.contracts.support.Checks.notBlank;
import static com.aidlc.contracts.support.Checks.notNull;
import static com.aidlc.contracts.support.Checks.orEmpty;

import java.util.List;

/**
 * Kết quả query {@code getStatus}: web app đọc qua endpoint tiến độ realtime.
 *
 * @param jobId          id job
 * @param state          trạng thái tổng
 * @param phase          phase hiện tại
 * @param currentStep    bước đang chạy (ví dụ {@code 2.3}, {@code LOCK}, {@code 3.6}) hoặc null
 * @param completedSteps các bước đã xong (theo thứ tự hoàn thành)
 * @param skippedSteps   các bước bị bỏ qua theo điều kiện
 * @param documentRevision số lần bộ tài liệu được sửa theo góp ý (0 = bản đầu)
 * @param units          trạng thái từng unit ở Construction
 * @param gate           Cổng G / FIX
 * @param outputs        file đầu ra mới nhất của từng bước
 * @param links          link Confluence / Jira / GitHub
 * @param blockedReason  lý do BLOCKED hoặc null
 * @param failureReason  lý do FAILED hoặc null
 */
public record JobStatus(
        String jobId,
        JobState state,
        JobPhase phase,
        String currentStep,
        List<String> completedSteps,
        List<String> skippedSteps,
        int documentRevision,
        List<UnitStatus> units,
        GateStatus gate,
        List<ArtifactRef> outputs,
        JobLinks links,
        String blockedReason,
        String failureReason) {

    public JobStatus {
        notBlank(jobId, "jobId");
        notNull(state, "state");
        notNull(phase, "phase");
        completedSteps = orEmpty(completedSteps);
        skippedSteps = orEmpty(skippedSteps);
        units = orEmpty(units);
        gate = gate == null ? GateStatus.notEvaluated() : gate;
        outputs = orEmpty(outputs);
        links = links == null ? JobLinks.empty() : links;
    }
}
