package com.aidlc.contracts.workflow.signal;

import static com.aidlc.contracts.support.Checks.notBlank;

/** Hủy job. */
public record CancelRequest(String requestedBy, String reason) {

    public CancelRequest {
        notBlank(requestedBy, "requestedBy");
        reason = reason == null || reason.isBlank() ? "cancelled by user" : reason;
    }
}
