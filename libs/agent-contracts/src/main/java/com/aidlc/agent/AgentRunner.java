package com.aidlc.agent;

/**
 * Chạy một bước AGENT (Lead + agent tham gia theo SKILL.md của bước).
 *
 * <p>Đây là điểm nối giữa workflow và agent runtime: activity {@code runAgentStep} gọi interface này.
 * Bản hiện tại là {@link StubAgentRunner}.
 * TODO(agent-runtime): thay bằng runner thật (LLM gateway, sandbox, MCP tool) — bean {@code AgentRunner}
 * trong {@code worker/.../config/AgentRunnerConfig.java}.
 *
 * <p>Yêu cầu với implementation:
 * <ul>
 *   <li>Đọc input qua {@link AgentWorkspace#read}, ghi mọi output khai báo trong stage graph qua
 *       {@link AgentWorkspace#write}. Không ghi path ngoài danh sách output.</li>
 *   <li>Có thể bị gọi lại (activity retry): ghi lại cùng path là ghi đè.</li>
 *   <li>Lỗi tạm thời (mạng, rate limit) → {@link AgentException} với {@code retryable = true}.</li>
 * </ul>
 */
public interface AgentRunner {

    AgentResult run(AgentRequest request, AgentWorkspace workspace);
}
