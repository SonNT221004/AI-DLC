package com.aidlc.worker.config;

import com.aidlc.agent.AgentRunner;
import com.aidlc.agent.FailureInjection;
import com.aidlc.agent.StubAgentRunner;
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
        log.warn("AgentRunner: StubAgentRunner ({} unit(s), {} injected failure(s)); no real agent runtime",
                props.stubUnitCount(), plan.size());
        return new StubAgentRunner(props.stubUnitCount(), plan);
    }
}
