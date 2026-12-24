package com.aidlc.worker.workflow;

import static com.aidlc.worker.workflow.WorkflowTestHarness.awaitStatus;
import static com.aidlc.worker.workflow.WorkflowTestHarness.input;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.aidlc.contracts.event.AidlcEvent;
import com.aidlc.contracts.workflow.AidlcJobWorkflow;
import com.aidlc.contracts.workflow.JobPhase;
import com.aidlc.contracts.workflow.JobState;
import com.aidlc.contracts.workflow.JobStatus;
import com.aidlc.contracts.workflow.signal.ApproveDocuments;
import com.aidlc.contracts.workflow.signal.CancelRequest;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Publish event lỗi: activity retry với cùng eventId; lỗi kéo dài không làm hỏng job. */
class EventPublishingWorkflowTest {

    static final String RG_COMPLETED = "job-e1:requirement_gathering.completed:1";

    @TempDir
    Path dir;

    static String audit(WorkflowTestHarness h, JobStatus s) {
        return s.outputs().stream().filter(r -> r.path().equals("aidlc-docs/audit/audit.md")).findFirst()
                .flatMap(r -> h.store.get(r.objectKey()))
                .map(b -> new String(b, StandardCharsets.UTF_8))
                .orElse("");
    }

    @Test
    void transientBrokerFailureIsRetriedWithTheSameEventId() {
        try (var h = new WorkflowTestHarness(dir)) {
            h.eventFailures.set(3);
            AidlcJobWorkflow wf = h.start(input("job-e1"));
            awaitStatus(wf, st -> st.state() == JobState.AWAITING_DOCUMENT_APPROVAL);
            await().atMost(Duration.ofSeconds(60)).until(() -> !h.events.isEmpty());

            // 3 lần lỗi + 1 lần thành công, cùng một id: consumer chống trùng được.
            assertThat(h.eventAttempts).containsExactly(RG_COMPLETED, RG_COMPLETED, RG_COMPLETED, RG_COMPLETED);
            assertThat(h.events).extracting(AidlcEvent::eventId).containsExactly(RG_COMPLETED);
            wf.cancel(new CancelRequest("user-1", null));
            WorkflowTestHarness.result(wf);
        }
    }

    @Test
    void eventThatCannotBePublishedForAnHourIsAuditedAndTheJobContinues() {
        try (var h = new WorkflowTestHarness(dir)) {
            h.eventFailures.set(-1);
            AidlcJobWorkflow wf = h.start(input("job-e2"));
            awaitStatus(wf, st -> st.state() == JobState.AWAITING_DOCUMENT_APPROVAL);
            // Cho thời gian (time-skipping) vượt hạn retry 1 giờ của ActivityPolicies.EVENTS.
            h.env.sleep(Duration.ofHours(2));
            assertThat(h.eventAttempts.size()).isGreaterThan(5);
            assertThat(h.events).isEmpty();

            h.eventFailures.set(0);
            wf.approveDocuments(new ApproveDocuments("reviewer-1", 0, null));
            // audit.md được ghi lại ở lần recordProgress kế tiếp (Construction bắt đầu).
            await().atMost(Duration.ofSeconds(60)).until(() -> audit(h, wf.getStatus()).contains("EVENT_NOT_PUBLISHED"));
            JobStatus s = wf.getStatus();
            assertThat(s.phase()).isEqualTo(JobPhase.CONSTRUCTION);
            assertThat(s.state()).isNotEqualTo(JobState.FAILED);
            assertThat(audit(h, s)).contains("job-e2:requirement_gathering.completed:1");
            wf.cancel(new CancelRequest("user-1", null));
            WorkflowTestHarness.result(wf);
        }
    }
}
