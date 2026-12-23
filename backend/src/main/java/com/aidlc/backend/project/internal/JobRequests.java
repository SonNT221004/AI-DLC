package com.aidlc.backend.project.internal;

import com.aidlc.contracts.report.FixRoute;
import com.aidlc.contracts.workflow.signal.BlockedAction;
import com.aidlc.contracts.workflow.signal.ReviewDecision;
import com.aidlc.contracts.workflow.signal.ReviewRoute;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.Map;

/** Body của các endpoint job. */
final class JobRequests {

    private JobRequests() {
    }

    /**
     * @param intent         ý định (đầu vào 1.1)
     * @param inputDocuments id trang Confluence làm đầu vào
     * @param stepFlags      bật/tắt bước có cờ (ví dụ {@code "2.2": false})
     */
    record Start(@NotBlank @Size(max = 20000) String intent, List<@NotBlank String> inputDocuments,
            Map<String, Boolean> stepFlags) {
    }

    record Approve(int documentRevision, @Size(max = 5000) String comment) {
    }

    /** @param targetSteps bước bị ảnh hưởng; rỗng = để workflow tự xác định từ feedback */
    record Changes(@NotBlank @Size(max = 20000) String feedback, List<String> targetSteps, int documentRevision) {
    }

    record Review(@NotNull ReviewDecision decision, ReviewRoute route, @Size(max = 20000) String comment,
            List<String> unitIds) {
    }

    record ResolveBlocked(@NotNull BlockedAction action, FixRoute route, @Size(max = 20000) String guidance) {
    }

    record Cancel(@Size(max = 2000) String reason) {
    }
}
