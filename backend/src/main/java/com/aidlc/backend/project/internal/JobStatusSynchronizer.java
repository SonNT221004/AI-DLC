package com.aidlc.backend.project.internal;

import com.aidlc.contracts.workflow.JobResult;
import com.aidlc.contracts.workflow.JobStatus;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Đồng bộ định kỳ job đang chạy từ Temporal vào DB: query trạng thái; nếu workflow đã đóng
 * thì lấy kết quả và kết thúc job. Nhờ vậy DB đúng kể cả khi không ai mở trang job.
 */
@Component
class JobStatusSynchronizer {

    private static final Logger log = LoggerFactory.getLogger(JobStatusSynchronizer.class);

    private final JobRepository jobs;
    private final JobWorkflowGateway workflows;
    private final JobRecorder recorder;
    private final TransactionTemplate tx;
    private final boolean enabled;

    JobStatusSynchronizer(JobRepository jobs, JobWorkflowGateway workflows, JobRecorder recorder, TransactionTemplate tx,
            ProjectProperties props) {
        this.enabled = props.jobs().syncEnabled();
        this.jobs = jobs;
        this.workflows = workflows;
        this.recorder = recorder;
        this.tx = tx;
    }

    @Scheduled(fixedDelayString = "${aidlc.jobs.sync-interval:PT10S}", initialDelayString = "PT15S")
    void syncAll() {
        if (!enabled) {
            return;
        }
        for (Job job : jobs.findActive()) {
            try {
                sync(job.id());
            } catch (RuntimeException e) {
                log.warn("sync job {} failed: {}", job.id(), e.toString());
            }
        }
    }

    void sync(UUID jobId) {
        sync(jobId, s -> { });
    }

    /**
     * Đồng bộ một job. {@code onLive} nhận trạng thái live (nếu query được) trước khi ghi DB, để SSE gửi kèm
     * trạng thái chi tiết khi event {@link JobChanged} đến sau commit.
     */
    Optional<JobStatus> sync(UUID jobId, java.util.function.Consumer<JobStatus> onLive) {
        String id = jobId.toString();
        Optional<JobStatus> status = workflows.queryStatus(id);
        status.ifPresent(onLive);
        Optional<JobResult> result = status.isPresent() && !status.get().state().isTerminal()
                ? Optional.empty()
                : workflows.closedResult(id);
        if (status.isEmpty() && result.isEmpty()) {
            return status;
        }
        tx.executeWithoutResult(t -> jobs.lockById(jobId).filter(Job::isActive).ifPresent(job -> {
            status.ifPresent(s -> recorder.apply(job, s));
            result.ifPresent(r -> recorder.apply(job, r));
        }));
        return status;
    }
}
