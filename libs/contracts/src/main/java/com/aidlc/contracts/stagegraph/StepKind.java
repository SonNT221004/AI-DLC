package com.aidlc.contracts.stagegraph;

/** Ai thực hiện bước. */
public enum StepKind {
    /** Code tất định trong activity (giai đoạn 0, LOCK, Cổng G, FIX). Không dùng LLM. */
    CODE,
    /** Gọi {@code runAgentStep} → AgentRunner (Lead + agent tham gia theo skill). */
    AGENT
}
