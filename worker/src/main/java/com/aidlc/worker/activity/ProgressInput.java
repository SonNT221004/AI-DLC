package com.aidlc.worker.activity;

import static com.aidlc.contracts.support.Checks.notNull;
import static com.aidlc.contracts.support.Checks.orEmpty;

import com.aidlc.contracts.workflow.ArtifactRef;
import com.aidlc.contracts.workflow.JobInput;
import com.aidlc.contracts.workflow.JobState;
import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * Trạng thái để ghi {@code aidlc-state.md} và {@code audit/audit.md}.
 *
 * @param job               job
 * @param workspace         phiên bản hiện tại của file (để giữ version khi nội dung không đổi)
 * @param state             trạng thái job
 * @param documentRevision  bản tài liệu
 * @param steps             trạng thái từng bước
 * @param audit             nhật ký từ đầu job
 * @param workspaceSummary  kết quả 0.2 dạng một dòng (null nếu chưa có)
 */
public record ProgressInput(
        JobInput job,
        Map<String, ArtifactRef> workspace,
        JobState state,
        int documentRevision,
        List<StepState> steps,
        List<AuditEntry> audit,
        String workspaceSummary) {

    public ProgressInput {
        notNull(job, "job");
        notNull(state, "state");
        workspace = orEmpty(workspace);
        steps = orEmpty(steps);
        audit = orEmpty(audit);
    }

    /** @param status {@code completed} | {@code skipped} | {@code pending} | {@code running} */
    public record StepState(String id, String name, String status, int runs) {
    }

    public record AuditEntry(Instant at, String actor, String action, String detail) {
    }
}
