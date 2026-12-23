package com.aidlc.worker.activity;

import static com.aidlc.contracts.support.Checks.orEmpty;

import java.util.Map;

/** @param tasks unitId → key task */
public record JiraSynced(String epicKey, String epicUrl, Map<String, String> tasks) {

    public JiraSynced {
        tasks = orEmpty(tasks);
    }
}
