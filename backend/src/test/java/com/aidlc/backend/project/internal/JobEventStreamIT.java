package com.aidlc.backend.project.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.aidlc.backend.IntegrationTestBase;
import com.aidlc.backend.notification.api.JobEventReceived;
import com.aidlc.contracts.event.EventType;
import com.aidlc.contracts.workflow.JobLinks;
import com.aidlc.contracts.workflow.JobPhase;
import com.aidlc.contracts.workflow.JobResult;
import com.aidlc.contracts.workflow.JobState;
import com.aidlc.contracts.workflow.JobStatus;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.test.web.servlet.MvcResult;

/** SSE tiến độ job: ảnh chụp đầu, poll live, không gửi trùng, heartbeat, event nghiệp vụ, kết thúc. */
class JobEventStreamIT extends IntegrationTestBase {

    @Autowired
    JobEventStream stream;

    @Autowired
    ApplicationEventPublisher events;

    record Started(Session admin, UUID projectId, UUID jobId) {
        String eventsUrl() {
            return "/api/orgs/" + admin.orgId() + "/jobs/" + jobId + "/events";
        }
    }

    Started startJob() throws Exception {
        Session admin = signup();
        connectAll(admin);
        var project = json(mvc.perform(authed(post("/api/orgs/" + admin.orgId() + "/projects"), admin)
                        .content(body(JobLifecycleIT.projectBody(unique("sse")))))
                .andExpect(status().isCreated()).andReturn());
        var job = json(mvc.perform(authed(post("/api/orgs/" + admin.orgId() + "/projects/" + project.get("id").asText()
                        + "/jobs"), admin).content(body(Map.of("intent", "x"))))
                .andExpect(status().isCreated()).andReturn());
        return new Started(admin, UUID.fromString(project.get("id").asText()), UUID.fromString(job.get("id").asText()));
    }

    static JobStatus live(UUID jobId, JobState state, String step) {
        return new JobStatus(jobId.toString(), state, JobPhase.REQUIREMENT_GATHERING, step, List.of(), List.of(), 0,
                List.of(), null, List.of(), JobLinks.empty(), null, null);
    }

    MvcResult subscribe(Started s) throws Exception {
        return mvc.perform(authed(get(s.eventsUrl()), s.admin()))
                .andExpect(request().asyncStarted())
                .andReturn();
    }

    static String sse(MvcResult r) throws Exception {
        return r.getResponse().getContentAsString(StandardCharsets.UTF_8);
    }

    static int count(String text, String needle) {
        return (int) Pattern.compile(Pattern.quote(needle)).matcher(text).results().count();
    }

    void awaitBody(MvcResult r, String needle) {
        await().atMost(Duration.ofSeconds(10)).until(() -> sse(r).contains(needle));
    }

    @Test
    void streamsSnapshotLiveProgressHeartbeatEventsAndEnd() throws Exception {
        Started s = startJob();
        String id = s.jobId().toString();
        when(workflows.queryStatus(id)).thenReturn(Optional.of(live(s.jobId(), JobState.REQUIREMENT_GATHERING, "1.1")));

        MvcResult sse = subscribe(s);
        awaitBody(sse, "\"currentStep\":\"1.1\"");
        assertThat(sse(sse)).contains("event:job").contains("retry:3000").contains("id:1");
        assertThat(stream.subscribers(s.jobId())).isEqualTo(1);

        // Tiến độ chỉ có trong query Temporal → poll đẩy view mới (kèm live).
        when(workflows.queryStatus(id)).thenReturn(Optional.of(live(s.jobId(), JobState.REQUIREMENT_GATHERING, "1.2")));
        stream.pollLive();
        awaitBody(sse, "\"currentStep\":\"1.2\"");
        int jobEvents = count(sse(sse), "event:job");

        // Không đổi gì → không gửi lại.
        stream.pollLive();
        stream.pollLive();
        assertThat(count(sse(sse), "event:job")).isEqualTo(jobEvents);

        stream.heartbeat();
        awaitBody(sse, ":keepalive");

        // Event nghiệp vụ từ worker (qua Notification).
        events.publishEvent(new JobEventReceived("evt-blocked-1", EventType.JOB_BLOCKED, s.admin().orgId().toString(),
                s.projectId().toString(), id));
        awaitBody(sse, "event:event");
        assertThat(sse(sse)).contains("evt-blocked-1");

        // Workflow đóng → job kết thúc → event job + end, stream đóng.
        when(workflows.queryStatus(id)).thenReturn(Optional.empty());
        when(workflows.closedResult(id)).thenReturn(Optional.of(new JobResult(JobState.COMPLETED, null, "aidlc-v1", null)));
        stream.pollLive();
        awaitBody(sse, "event:end");
        assertThat(sse(sse)).contains("\"state\":\"COMPLETED\"").contains("aidlc-v1");
        await().atMost(Duration.ofSeconds(5)).until(() -> stream.subscribers(s.jobId()) == 0);
    }

    @Test
    void finishedJobSendsSnapshotAndEndImmediately() throws Exception {
        Started s = startJob();
        String id = s.jobId().toString();
        when(workflows.queryStatus(id)).thenReturn(Optional.empty());
        when(workflows.closedResult(id)).thenReturn(Optional.of(new JobResult(JobState.CANCELLED, null, null, "stop")));
        // Đồng bộ ghi trạng thái kết thúc vào DB (như job đồng bộ định kỳ).
        syncer.sync(s.jobId());
        MvcResult sse = mvc.perform(authed(get(s.eventsUrl()), s.admin())).andReturn();
        awaitBody(sse, "event:end");
        assertThat(sse(sse)).contains("\"state\":\"CANCELLED\"");
        assertThat(stream.subscribers(s.jobId())).isZero();
    }

    @Autowired
    JobStatusSynchronizer syncer;

    /** Query báo COMPLETED khi workflow còn chạy activity cuối: chưa kết thúc job, chờ JobResult (có tag). */
    @Test
    void terminalStateFromQueryWaitsForWorkflowResultBeforeEnding() throws Exception {
        Started s = startJob();
        String id = s.jobId().toString();
        when(workflows.queryStatus(id)).thenReturn(Optional.of(live(s.jobId(), JobState.COMPLETED, null)));
        MvcResult sse = subscribe(s);
        awaitBody(sse, "\"state\":\"COMPLETED\"");
        assertThat(sse(sse)).doesNotContain("event:end");
        assertThat(stream.subscribers(s.jobId())).isEqualTo(1);

        when(workflows.closedResult(id)).thenReturn(Optional.of(new JobResult(JobState.COMPLETED, null, "aidlc-v9", null)));
        stream.pollLive();
        awaitBody(sse, "event:end");
        assertThat(sse(sse)).contains("\"releaseTag\":\"aidlc-v9\"");
        var view = json(mvc.perform(authed(get("/api/orgs/" + s.admin().orgId() + "/jobs/" + id), s.admin()))
                .andExpect(status().isOk()).andReturn());
        assertThat(view.get("releaseTag").asText()).isEqualTo("aidlc-v9");
        assertThat(view.get("endedAt").isNull()).isFalse();
    }

    @Test
    void otherOrgsCannotSubscribe() throws Exception {
        Started s = startJob();
        Session other = signup();
        mvc.perform(authed(get("/api/orgs/" + other.orgId() + "/jobs/" + s.jobId() + "/events"), other))
                .andExpect(status().isNotFound());
        mvc.perform(authed(get(s.eventsUrl()), other)).andExpect(status().isNotFound());
        mvc.perform(get(s.eventsUrl())).andExpect(status().isUnauthorized());
    }
}
