package com.aidlc.backend.project.internal;

import com.aidlc.backend.platform.web.ApiException;
import com.aidlc.contracts.workflow.AidlcJobWorkflow;
import com.aidlc.contracts.workflow.JobInput;
import com.aidlc.contracts.workflow.JobResult;
import com.aidlc.contracts.workflow.JobState;
import com.aidlc.contracts.workflow.JobStatus;
import com.aidlc.contracts.workflow.signal.ApproveDocuments;
import com.aidlc.contracts.workflow.signal.CancelRequest;
import com.aidlc.contracts.workflow.signal.DocumentChangeRequest;
import com.aidlc.contracts.workflow.signal.ResolveBlocked;
import com.aidlc.contracts.workflow.signal.ReviewResult;
import io.temporal.api.common.v1.WorkflowExecution;
import io.temporal.api.enums.v1.WorkflowExecutionStatus;
import io.temporal.api.enums.v1.WorkflowIdReusePolicy;
import io.temporal.api.workflowservice.v1.DescribeWorkflowExecutionRequest;
import io.temporal.client.WorkflowClient;
import io.temporal.client.WorkflowExecutionAlreadyStarted;
import io.temporal.client.WorkflowNotFoundException;
import io.temporal.client.WorkflowOptions;
import io.temporal.client.WorkflowStub;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Bản thật của {@link JobWorkflowGateway} dùng Temporal Java SDK (typed stub từ libs/contracts). */
class TemporalJobWorkflowGateway implements JobWorkflowGateway {

    private static final Logger log = LoggerFactory.getLogger(TemporalJobWorkflowGateway.class);

    private final WorkflowClient client;

    TemporalJobWorkflowGateway(WorkflowClient client) {
        this.client = client;
    }

    @Override
    public void start(JobInput input) {
        WorkflowOptions options = WorkflowOptions.newBuilder()
                .setWorkflowId(input.jobId())
                .setTaskQueue(AidlcJobWorkflow.TASK_QUEUE)
                // Một jobId chỉ chạy đúng một lần; cycle mới là job mới.
                .setWorkflowIdReusePolicy(WorkflowIdReusePolicy.WORKFLOW_ID_REUSE_POLICY_REJECT_DUPLICATE)
                .build();
        AidlcJobWorkflow stub = client.newWorkflowStub(AidlcJobWorkflow.class, options);
        try {
            WorkflowClient.start(stub::run, input);
        } catch (WorkflowExecutionAlreadyStarted e) {
            throw ApiException.conflict("workflow for job " + input.jobId() + " already exists");
        } catch (RuntimeException e) {
            log.error("cannot start workflow {}", input.jobId(), e);
            throw ApiException.badGateway("workflow engine unavailable");
        }
    }

    @Override
    public void approveDocuments(String jobId, ApproveDocuments signal) {
        signal(jobId, w -> w.approveDocuments(signal));
    }

    @Override
    public void requestDocumentChanges(String jobId, DocumentChangeRequest signal) {
        signal(jobId, w -> w.requestDocumentChanges(signal));
    }

    @Override
    public void cancel(String jobId, CancelRequest signal) {
        signal(jobId, w -> w.cancel(signal));
    }

    @Override
    public void reviewResult(String jobId, ReviewResult signal) {
        signal(jobId, w -> w.reviewResult(signal));
    }

    @Override
    public void resolveBlocked(String jobId, ResolveBlocked signal) {
        signal(jobId, w -> w.resolveBlocked(signal));
    }

    private void signal(String jobId, Consumer<AidlcJobWorkflow> send) {
        try {
            send.accept(client.newWorkflowStub(AidlcJobWorkflow.class, jobId));
        } catch (WorkflowNotFoundException e) {
            throw ApiException.conflict("job " + jobId + " is not running");
        } catch (RuntimeException e) {
            log.error("cannot signal workflow {}", jobId, e);
            throw ApiException.badGateway("workflow engine unavailable");
        }
    }

    @Override
    public Optional<JobStatus> queryStatus(String jobId) {
        try {
            return Optional.ofNullable(client.newWorkflowStub(AidlcJobWorkflow.class, jobId).getStatus());
        } catch (RuntimeException e) {
            log.debug("query {} failed: {}", jobId, e.toString());
            return Optional.empty();
        }
    }

    @Override
    public Optional<JobResult> closedResult(String jobId) {
        try {
            var response = client.getWorkflowServiceStubs().blockingStub().describeWorkflowExecution(
                    DescribeWorkflowExecutionRequest.newBuilder()
                            .setNamespace(client.getOptions().getNamespace())
                            .setExecution(WorkflowExecution.newBuilder().setWorkflowId(jobId))
                            .build());
            WorkflowExecutionStatus status = response.getWorkflowExecutionInfo().getStatus();
            return switch (status) {
                case WORKFLOW_EXECUTION_STATUS_RUNNING, WORKFLOW_EXECUTION_STATUS_UNSPECIFIED -> Optional.empty();
                case WORKFLOW_EXECUTION_STATUS_COMPLETED -> {
                    WorkflowStub stub = client.newUntypedWorkflowStub(jobId, Optional.empty(), Optional.empty());
                    yield Optional.of(stub.getResult(5, TimeUnit.SECONDS, JobResult.class));
                }
                case WORKFLOW_EXECUTION_STATUS_CANCELED -> Optional.of(new JobResult(JobState.CANCELLED, null, null, "workflow cancelled"));
                case WORKFLOW_EXECUTION_STATUS_TERMINATED -> Optional.of(new JobResult(JobState.FAILED, null, null, "workflow terminated"));
                case WORKFLOW_EXECUTION_STATUS_TIMED_OUT -> Optional.of(new JobResult(JobState.FAILED, null, null, "workflow timed out"));
                default -> Optional.of(new JobResult(JobState.FAILED, null, null, "workflow " + status.name().toLowerCase()));
            };
        } catch (Exception e) {
            log.debug("describe {} failed: {}", jobId, e.toString());
            return Optional.empty();
        }
    }
}
