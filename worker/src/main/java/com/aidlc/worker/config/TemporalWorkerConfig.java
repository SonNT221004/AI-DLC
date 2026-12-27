package com.aidlc.worker.config;

import com.aidlc.contracts.workflow.AidlcJobWorkflow;
import com.aidlc.worker.activity.AgentActivities;
import com.aidlc.worker.activity.EventActivities;
import com.aidlc.worker.activity.OrchestratorActivities;
import com.aidlc.worker.activity.PublishActivities;
import com.aidlc.worker.construction.ConstructionActivities;
import com.aidlc.worker.workflow.AidlcJobWorkflowImpl;
import com.aidlc.worker.workflow.UnitPipelineWorkflowImpl;
import io.temporal.client.WorkflowClient;
import io.temporal.client.WorkflowClientOptions;
import io.temporal.serviceclient.WorkflowServiceStubs;
import io.temporal.serviceclient.WorkflowServiceStubsOptions;
import io.temporal.worker.Worker;
import io.temporal.worker.WorkerFactory;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.event.EventListener;

/** Kết nối Temporal, đăng ký workflow + activity trên task queue {@value AidlcJobWorkflow#TASK_QUEUE}. */
@Configuration
@EnableConfigurationProperties(WorkerProperties.class)
public class TemporalWorkerConfig {

    /** Interceptor dùng chung cho mọi worker (kể cả test harness): heartbeat tự động (D-M9.3). */
    static final AutoHeartbeatInterceptor HEARTBEATS = new AutoHeartbeatInterceptor();

    public static io.temporal.worker.WorkerFactoryOptions.Builder factoryOptionsBuilder() {
        return io.temporal.worker.WorkerFactoryOptions.newBuilder().setWorkerInterceptors(HEARTBEATS);
    }

    static io.temporal.worker.WorkerFactoryOptions factoryOptions() {
        return factoryOptionsBuilder().build();
    }

    private static final Logger log = LoggerFactory.getLogger(TemporalWorkerConfig.class);

    /** Đăng ký mọi workflow/activity của AIDLC lên một worker. Dùng chung cho app và test. */
    public static void register(Worker worker, OrchestratorActivities orchestrator, AgentActivities agents,
            PublishActivities publisher, EventActivities events, ConstructionActivities construction) {
        worker.registerWorkflowImplementationTypes(AidlcJobWorkflowImpl.class, UnitPipelineWorkflowImpl.class);
        worker.registerActivitiesImplementations(orchestrator, agents, publisher, events, construction);
    }

    @Configuration
    @ConditionalOnProperty(name = "aidlc.worker.enabled", havingValue = "true", matchIfMissing = true)
    static class Runtime {

        @Bean(destroyMethod = "shutdown")
        WorkflowServiceStubs workflowServiceStubs(WorkerProperties props) {
            // Kết nối lazy: worker khởi động được khi Temporal chưa sẵn sàng, poll sẽ tự thử lại.
            return WorkflowServiceStubs.newServiceStubs(WorkflowServiceStubsOptions.newBuilder()
                    .setTarget(props.temporal().address())
                    .build());
        }

        @Bean
        WorkflowClient workflowClient(WorkflowServiceStubs stubs, WorkerProperties props) {
            return WorkflowClient.newInstance(stubs, WorkflowClientOptions.newBuilder()
                    .setNamespace(props.temporal().namespace())
                    .build());
        }

        @Bean(destroyMethod = "shutdown")
        WorkerFactory workerFactory(WorkflowClient client, OrchestratorActivities orchestrator, AgentActivities agents,
                PublishActivities publisher, EventActivities events, ConstructionActivities construction) {
            WorkerFactory factory = WorkerFactory.newInstance(client, factoryOptions());
            register(factory.newWorker(AidlcJobWorkflow.TASK_QUEUE), orchestrator, agents, publisher, events, construction);
            return factory;
        }

        @EventListener(ApplicationReadyEvent.class)
        void start(ApplicationReadyEvent event) {
            WorkerFactory factory = event.getApplicationContext().getBean(WorkerFactory.class);
            WorkerProperties props = event.getApplicationContext().getBean(WorkerProperties.class);
            factory.start();
            log.info("Temporal worker started: {} namespace={} taskQueue={}", props.temporal().address(),
                    props.temporal().namespace(), AidlcJobWorkflow.TASK_QUEUE);
        }
    }
}
