package com.aidlc.worker.activity;

import static com.aidlc.contracts.support.Checks.notNull;
import static com.aidlc.contracts.support.Checks.orEmpty;

import com.aidlc.contracts.workflow.JobInput;
import com.aidlc.worker.stagegraph.UnitSpec;
import java.util.List;
import java.util.Map;

/** @param pages link Confluence (path → URL) để ghi vào mô tả epic/task */
public record SyncJiraInput(JobInput job, List<UnitSpec> units, Map<String, String> pages) {

    public SyncJiraInput {
        notNull(job, "job");
        units = orEmpty(units);
        pages = orEmpty(pages);
    }
}
