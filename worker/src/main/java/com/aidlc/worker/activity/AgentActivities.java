package com.aidlc.worker.activity;

import io.temporal.activity.ActivityInterface;

/** Bước AGENT: gọi {@link com.aidlc.agent.AgentRunner}. */
@ActivityInterface
public interface AgentActivities {

    StepOutcome runAgentStep(StepRunInput input);
}
