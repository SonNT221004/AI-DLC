package com.aidlc.backend.project.internal;

import com.aidlc.contracts.workflow.JobInput;
import com.aidlc.contracts.workflow.JobResult;
import com.aidlc.contracts.workflow.JobStatus;
import com.aidlc.contracts.workflow.signal.ApproveDocuments;
import com.aidlc.contracts.workflow.signal.CancelRequest;
import com.aidlc.contracts.workflow.signal.DocumentChangeRequest;
import com.aidlc.contracts.workflow.signal.ResolveBlocked;
import com.aidlc.contracts.workflow.signal.ReviewResult;
import java.util.Optional;

/**
 * Cầu nối duy nhất từ backend tới Temporal ({@code workflowId = jobId}).
 * Tách thành interface để test backend không cần Temporal server.
 */
public interface JobWorkflowGateway {

    /** Start workflow; job đã có workflow (kể cả đã kết thúc) → {@code ApiException.conflict}. */
    void start(JobInput input);

    void approveDocuments(String jobId, ApproveDocuments signal);

    void requestDocumentChanges(String jobId, DocumentChangeRequest signal);

    void cancel(String jobId, CancelRequest signal);

    void reviewResult(String jobId, ReviewResult signal);

    void resolveBlocked(String jobId, ResolveBlocked signal);

    /** Query trạng thái; rỗng khi không hỏi được (Temporal/worker chưa sẵn sàng). */
    Optional<JobStatus> queryStatus(String jobId);

    /** Kết quả nếu workflow đã đóng; rỗng khi còn chạy hoặc không hỏi được. */
    Optional<JobResult> closedResult(String jobId);
}
