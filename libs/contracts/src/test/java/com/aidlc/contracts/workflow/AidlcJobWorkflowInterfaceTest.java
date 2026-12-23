package com.aidlc.contracts.workflow;

import static org.assertj.core.api.Assertions.assertThat;

import io.temporal.common.metadata.POJOWorkflowInterfaceMetadata;
import io.temporal.common.metadata.POJOWorkflowMethodMetadata;
import io.temporal.common.metadata.WorkflowMethodType;
import java.util.Map;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

/** Interface hợp lệ với Temporal SDK và tên signal/query khớp tài liệu. */
class AidlcJobWorkflowInterfaceTest {

    @Test
    void interfaceIsAValidTemporalWorkflowInterface() {
        var metadata = POJOWorkflowInterfaceMetadata.newInstance(AidlcJobWorkflow.class);

        Map<String, WorkflowMethodType> methods = metadata.getMethodsMetadata().stream()
                .collect(Collectors.toMap(POJOWorkflowMethodMetadata::getName, POJOWorkflowMethodMetadata::getType));

        assertThat(methods).containsExactlyInAnyOrderEntriesOf(Map.of(
                "AidlcJob", WorkflowMethodType.WORKFLOW,
                "approveDocuments", WorkflowMethodType.SIGNAL,
                "requestDocumentChanges", WorkflowMethodType.SIGNAL,
                "cancel", WorkflowMethodType.SIGNAL,
                "reviewResult", WorkflowMethodType.SIGNAL,
                "resolveBlocked", WorkflowMethodType.SIGNAL,
                "unitProgress", WorkflowMethodType.SIGNAL,
                "getStatus", WorkflowMethodType.QUERY));
    }
}
