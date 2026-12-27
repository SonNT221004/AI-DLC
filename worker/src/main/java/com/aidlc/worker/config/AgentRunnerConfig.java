package com.aidlc.worker.config;

import com.aidlc.agent.AgentRunner;
import com.aidlc.agent.FailureInjection;
import com.aidlc.agent.StubAgentRunner;
import java.time.Duration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Chọn {@link AgentRunner} cho activity {@code runAgentStep}.
 *
 * <p>TODO(agent-runtime): khi có agent runtime thật, khai báo bean {@code AgentRunner} khác ở đây
 * (bean này chỉ tạo khi chưa có bean nào).
 */
@Configuration
public class AgentRunnerConfig {

    private static final Logger log = LoggerFactory.getLogger(AgentRunnerConfig.class);

    @Bean
    @ConditionalOnMissingBean(AgentRunner.class)
    AgentRunner stubAgentRunner(WorkerProperties props) {
        var plan = FailureInjection.parseList(props.stubFailurePlan());
        log.warn("AgentRunner: StubAgentRunner ({} unit(s), {} injected failure(s), delay {}); no real agent runtime",
                props.stubUnitCount(), plan.size(), props.stubStepDelay());
        StubAgentRunner stub = new StubAgentRunner(props.stubUnitCount(), plan);
        return delayed(stub, props.stubStepDelay());
    }

    /** Giả lập agent chạy lâu: chờ trước khi chạy bước (activity vẫn heartbeat, D-M9.3). */
    static AgentRunner delayed(AgentRunner runner, Duration delay) {
        if (delay.isZero()) {
            return runner;
        }
        return (request, workspace) -> {
            try {
                Thread.sleep(delay.toMillis());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("interrupted", e);
            }
            return runner.run(request, workspace);
        };
    }
}
