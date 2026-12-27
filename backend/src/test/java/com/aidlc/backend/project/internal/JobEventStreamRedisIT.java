package com.aidlc.backend.project.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.Mockito.when;

import com.aidlc.backend.notification.api.JobEventReceived;
import com.aidlc.contracts.event.EventType;
import com.aidlc.contracts.workflow.JobState;
import java.time.Duration;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MvcResult;
import org.testcontainers.containers.GenericContainer;

/** {@code aidlc.jobs.sse-fanout=redis}: tín hiệu đi qua Redis pub/sub, kể cả từ instance khác (D-M9.2). */
@TestPropertySource(properties = "aidlc.jobs.sse-fanout=redis")
class JobEventStreamRedisIT extends JobEventStreamIT {

    static final GenericContainer<?> REDIS = new GenericContainer<>("redis:7-alpine").withExposedPorts(6379);

    static {
        REDIS.start();
    }

    @DynamicPropertySource
    static void redis(DynamicPropertyRegistry r) {
        r.add("spring.data.redis.host", REDIS::getHost);
        r.add("spring.data.redis.port", () -> REDIS.getMappedPort(6379));
    }

    @Autowired
    StringRedisTemplate redis;

    @Autowired
    ApplicationContext context;

    @Autowired
    ApplicationEventPublisher publisher;

    @Test
    void usesRedisFanout() {
        assertThat(context.getBeanNamesForType(JobStreamFanout.class)).containsExactly("redisJobStreamFanout");
    }

    @Test
    void signalPublishedByAnotherInstanceReachesThisInstancesClients() throws Exception {
        Started s = startJob();
        String id = s.jobId().toString();
        when(workflows.queryStatus(id)).thenReturn(Optional.of(live(s.jobId(), JobState.REQUIREMENT_GATHERING, "1.1")));
        MvcResult sse = subscribe(s);
        awaitBody(sse, "event:job");

        // Instance khác publish (cùng định dạng JSON) → instance này gửi cho client của mình.
        String payload = mapper.writeValueAsString(new JobStreamSignal(s.jobId(), new JobEventReceived("evt-remote-1",
                EventType.JOB_BLOCKED, s.admin().orgId().toString(), s.projectId().toString(), id)));
        await().atMost(Duration.ofSeconds(10)).until(() -> {
            redis.convertAndSend(JobStreamFanout.CHANNEL, payload);
            return sse(sse).contains("evt-remote-1");
        });

        // Event phát ở instance này cũng đi vòng qua Redis (không có fan-out local).
        publisher.publishEvent(new JobEventReceived("evt-local-1", EventType.DEVELOPMENT_COMPLETED,
                s.admin().orgId().toString(), s.projectId().toString(), id));
        awaitBody(sse, "evt-local-1");
    }
}
