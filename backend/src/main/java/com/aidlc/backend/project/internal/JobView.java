package com.aidlc.backend.project.internal;

import com.aidlc.contracts.workflow.JobLinks;
import com.aidlc.contracts.workflow.JobPhase;
import com.aidlc.contracts.workflow.JobState;
import com.aidlc.contracts.workflow.JobStatus;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Trạng thái job trả cho client.
 *
 * @param live trạng thái chi tiết lấy trực tiếp từ workflow (unit, cổng G, outputs...);
 *             null khi job đã kết thúc hoặc không query được
 */
record JobView(
        UUID id,
        UUID projectId,
        UUID orgId,
        int cycle,
        JobState state,
        JobPhase phase,
        String currentStep,
        int documentRevision,
        String intent,
        List<String> inputDocuments,
        UUID requestedBy,
        JobLinks links,
        String failureReason,
        String releaseTag,
        Instant startedAt,
        Instant endedAt,
        JobStatus live) {
}
