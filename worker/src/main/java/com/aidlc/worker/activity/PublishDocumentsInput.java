package com.aidlc.worker.activity;

import static com.aidlc.contracts.support.Checks.notNull;
import static com.aidlc.contracts.support.Checks.orEmpty;

import com.aidlc.contracts.workflow.ArtifactRef;
import com.aidlc.contracts.workflow.JobInput;
import java.util.List;

/** @param documents file cần đẩy (Markdown, JSON), theo thứ tự hiển thị */
public record PublishDocumentsInput(JobInput job, List<ArtifactRef> documents, int documentRevision) {

    public PublishDocumentsInput {
        notNull(job, "job");
        documents = orEmpty(documents);
    }
}
