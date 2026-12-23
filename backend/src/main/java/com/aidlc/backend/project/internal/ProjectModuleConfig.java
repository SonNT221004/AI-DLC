package com.aidlc.backend.project.internal;

import com.aidlc.backend.platform.persistence.ModuleSchema;
import io.temporal.client.WorkflowClient;
import io.temporal.client.WorkflowClientOptions;
import io.temporal.serviceclient.WorkflowServiceStubs;
import io.temporal.serviceclient.WorkflowServiceStubsOptions;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
@EnableConfigurationProperties(ProjectProperties.class)
class ProjectModuleConfig {

    @Bean
    ModuleSchema projectSchema() {
        return ModuleSchema.of("project");
    }

    /** Kết nối lazy: backend khởi động được kể cả khi Temporal chưa lên. */
    @Bean(destroyMethod = "shutdown")
    @ConditionalOnMissingBean
    WorkflowServiceStubs workflowServiceStubs(ProjectProperties props) {
        return WorkflowServiceStubs.newServiceStubs(WorkflowServiceStubsOptions.newBuilder()
                .setTarget(props.temporal().address())
                .setRpcQueryTimeout(props.temporal().queryTimeout())
                .build());
    }

    @Bean
    @ConditionalOnMissingBean
    WorkflowClient workflowClient(WorkflowServiceStubs stubs, ProjectProperties props) {
        return WorkflowClient.newInstance(stubs, WorkflowClientOptions.newBuilder()
                .setNamespace(props.temporal().namespace())
                .build());
    }

    @Bean
    @ConditionalOnMissingBean
    JobWorkflowGateway jobWorkflowGateway(WorkflowClient client) {
        return new TemporalJobWorkflowGateway(client);
    }
}
