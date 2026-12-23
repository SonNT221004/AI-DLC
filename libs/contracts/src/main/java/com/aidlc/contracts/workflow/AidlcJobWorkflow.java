package com.aidlc.contracts.workflow;

import com.aidlc.contracts.workflow.signal.ApproveDocuments;
import com.aidlc.contracts.workflow.signal.CancelRequest;
import com.aidlc.contracts.workflow.signal.DocumentChangeRequest;
import com.aidlc.contracts.workflow.signal.ResolveBlocked;
import com.aidlc.contracts.workflow.signal.ReviewResult;
import io.temporal.workflow.QueryMethod;
import io.temporal.workflow.SignalMethod;
import io.temporal.workflow.WorkflowInterface;
import io.temporal.workflow.WorkflowMethod;

/**
 * Một lần chạy AIDLC (job). {@code workflowId = jobId}.
 *
 * <p>Chỉ module Project ở backend giữ Temporal client và gọi interface này
 * (start, signal, query). Implementation nằm ở worker.
 */
@WorkflowInterface
public interface AidlcJobWorkflow {

    /** Task queue của workflow job và các activity tất định. */
    String TASK_QUEUE = "aidlc-jobs";

    /** Tên workflow type; cố định để không phụ thuộc tên class implementation. */
    String WORKFLOW_TYPE = "AidlcJob";

    @WorkflowMethod(name = WORKFLOW_TYPE)
    JobResult run(JobInput input);

    /** Người duyệt chấp nhận bộ tài liệu Requirement Gathering → sang Construction. */
    @SignalMethod
    void approveDocuments(ApproveDocuments signal);

    /** Người duyệt góp ý tài liệu → chạy lại các bước bị ảnh hưởng. */
    @SignalMethod
    void requestDocumentChanges(DocumentChangeRequest signal);

    /** Hủy job ở bất kỳ thời điểm nào. */
    @SignalMethod
    void cancel(CancelRequest signal);

    /** Kết quả review Pull Request (từ GitHub webhook hoặc web app). */
    @SignalMethod
    void reviewResult(ReviewResult signal);

    /** Con người xử lý job đang BLOCKED (vòng FIX quá số lượt cho phép). */
    @SignalMethod
    void resolveBlocked(ResolveBlocked signal);

    /**
     * Nội bộ: workflow con của từng unit (Construction) báo tiến độ cho workflow job, để
     * {@link #getStatus()} trả được trạng thái unit. Backend không gửi signal này.
     */
    @SignalMethod
    void unitProgress(UnitStatus status);

    @QueryMethod
    JobStatus getStatus();
}
