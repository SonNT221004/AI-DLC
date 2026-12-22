package com.aidlc.contracts.workflow;

/** Vị trí của một unit trong pipeline Construction per-unit. */
public enum UnitStage {
    PENDING,
    /** 3.1 ‖ (3.2 → 3.3). */
    DESIGNING,
    /** Orchestrator đối chiếu và khóa phiên bản. */
    LOCKING,
    /** 3.5a ‖ 3.5b. */
    IMPLEMENTING,
    /** Đã commit lên branch job, chờ 3.6 chung. */
    COMMITTED,
    FAILED
}
