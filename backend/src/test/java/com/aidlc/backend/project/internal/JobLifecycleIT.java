package com.aidlc.backend.project.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.aidlc.backend.IntegrationTestBase;
import com.aidlc.backend.platform.web.ApiException;
import com.aidlc.contracts.workflow.ArtifactRef;
import com.aidlc.contracts.workflow.JobInput;
import com.aidlc.contracts.workflow.JobLinks;
import com.aidlc.contracts.workflow.JobPhase;
import com.aidlc.contracts.workflow.JobResult;
import com.aidlc.contracts.workflow.JobState;
import com.aidlc.contracts.workflow.JobStatus;
import com.aidlc.contracts.workflow.signal.ApproveDocuments;
import com.aidlc.contracts.workflow.signal.CancelRequest;
import com.aidlc.contracts.workflow.signal.ResolveBlocked;
import com.aidlc.contracts.workflow.signal.ReviewResult;
import com.aidlc.contracts.workflow.signal.ReviewRoute;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;

class JobLifecycleIT extends IntegrationTestBase {

    @Autowired
    JobStatusSynchronizer sync;

    static Map<String, Object> projectBody(String name) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("name", name);
        m.put("description", "demo");
        m.put("repository", Map.of("owner", "acme", "name", "shop", "baseBranch", "main"));
        m.put("confluenceSpace", "SHOP");
        m.put("jiraProjectKey", "SHOP");
        m.put("hasUi", true);
        m.put("modifyExistingOnly", false);
        m.put("hasPublicApi", true);
        return m;
    }

    UUID createProject(Session s) throws Exception {
        var res = json(mvc.perform(authed(post("/api/orgs/" + s.orgId() + "/projects"), s)
                        .content(body(projectBody(unique("shop")))))
                .andExpect(status().isCreated()).andReturn());
        return UUID.fromString(res.get("id").asText());
    }

    UUID startJob(Session s, UUID projectId) throws Exception {
        var res = json(mvc.perform(authed(post("/api/orgs/" + s.orgId() + "/projects/" + projectId + "/jobs"), s)
                        .content(body(Map.of("intent", "Bán hàng online", "inputDocuments", List.of("123")))))
                .andExpect(status().isCreated()).andReturn());
        return UUID.fromString(res.get("id").asText());
    }

    @Test
    void startRequiresBothConnections() throws Exception {
        Session admin = signup();
        UUID projectId = createProject(admin);
        mvc.perform(authed(post("/api/orgs/" + admin.orgId() + "/projects/" + projectId + "/jobs"), admin)
                        .content(body(Map.of("intent", "x"))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.detail").value("connect atlassian before starting a job"));
        connect(admin, "ATLASSIAN");
        mvc.perform(authed(post("/api/orgs/" + admin.orgId() + "/projects/" + projectId + "/jobs"), admin)
                        .content(body(Map.of("intent", "x"))))
                .andExpect(status().isConflict());
        verify(workflows, never()).start(any());
    }

    @Test
    void startBuildsWorkflowInputFromProjectAndRejectsSecondRunningJob() throws Exception {
        Session admin = signup();
        connectAll(admin);
        UUID projectId = createProject(admin);
        UUID jobId = startJob(admin, projectId);

        ArgumentCaptor<JobInput> input = ArgumentCaptor.forClass(JobInput.class);
        verify(workflows).start(input.capture());
        JobInput in = input.getValue();
        assertThat(in.jobId()).isEqualTo(jobId.toString());
        assertThat(in.projectId()).isEqualTo(projectId.toString());
        assertThat(in.orgId()).isEqualTo(admin.orgId().toString());
        assertThat(in.requestedBy()).isEqualTo(admin.userId().toString());
        assertThat(in.cycle()).isEqualTo(1);
        assertThat(in.inputDocuments()).containsExactly("123");
        assertThat(in.repository().owner()).isEqualTo("acme");
        assertThat(in.jiraProject()).isEqualTo("SHOP");
        assertThat(in.profile().hasUi()).isTrue();

        mvc.perform(authed(post("/api/orgs/" + admin.orgId() + "/projects/" + projectId + "/jobs"), admin)
                        .content(body(Map.of("intent", "again"))))
                .andExpect(status().isConflict());

        // Dự án có job đang chạy: không sửa, không xóa.
        mvc.perform(authed(put("/api/orgs/" + admin.orgId() + "/projects/" + projectId), admin)
                        .content(body(projectBody(unique("renamed")))))
                .andExpect(status().isConflict());
        mvc.perform(authed(delete("/api/orgs/" + admin.orgId() + "/projects/" + projectId), admin))
                .andExpect(status().isConflict());

        var history = json(mvc.perform(authed(get("/api/orgs/" + admin.orgId() + "/jobs/" + jobId + "/history"), admin))
                .andExpect(status().isOk()).andReturn());
        assertThat(history.get(0).get("kind").asText()).isEqualTo("STARTED");
    }

    @Test
    void workflowStartFailureLeavesNoJob() throws Exception {
        Session admin = signup();
        connectAll(admin);
        UUID projectId = createProject(admin);
        doThrow(ApiException.badGateway("workflow engine unavailable")).when(workflows).start(any());

        mvc.perform(authed(post("/api/orgs/" + admin.orgId() + "/projects/" + projectId + "/jobs"), admin)
                        .content(body(Map.of("intent", "x"))))
                .andExpect(status().isBadGateway());
        var jobs = json(mvc.perform(authed(get("/api/orgs/" + admin.orgId() + "/projects/" + projectId + "/jobs"), admin))
                .andReturn());
        assertThat(jobs).isEmpty();
    }

    @Test
    void quotaLimitsActiveJobs() throws Exception {
        Session admin = signup();
        connectAll(admin);
        mvc.perform(authed(put("/api/orgs/" + admin.orgId() + "/quota"), admin)
                        .content(body(Map.of("maxActiveJobs", 1, "maxJobsPerMonth", 10))))
                .andExpect(status().isOk());
        startJob(admin, createProject(admin));
        UUID second = createProject(admin);
        mvc.perform(authed(post("/api/orgs/" + admin.orgId() + "/projects/" + second + "/jobs"), admin)
                        .content(body(Map.of("intent", "x"))))
                .andExpect(status().isTooManyRequests());
    }

    @Test
    void signalsCheckRolesAndAreRecorded() throws Exception {
        Session admin = signup();
        Session member = addMember(admin, "MEMBER");
        Session reviewer = addMember(admin, "REVIEWER");
        connectAll(admin);
        UUID jobId = startJob(member, createProject(member));
        String base = "/api/orgs/" + admin.orgId() + "/jobs/" + jobId;

        mvc.perform(authed(post(base + "/approve"), member).content(body(Map.of("documentRevision", 1))))
                .andExpect(status().isForbidden());
        mvc.perform(authed(post(base + "/approve"), reviewer).content(body(Map.of("documentRevision", 1, "comment", "ok"))))
                .andExpect(status().isAccepted());
        verify(workflows).approveDocuments(eq(jobId.toString()), eq(new ApproveDocuments(reviewer.userId().toString(), 1, "ok")));

        mvc.perform(authed(post(base + "/review"), reviewer)
                        .content(body(Map.of("decision", "CHANGES_REQUESTED", "comment", "fix"))))
                .andExpect(status().isBadRequest());   // thiếu route
        mvc.perform(authed(post(base + "/review"), reviewer)
                        .content(body(Map.of("decision", "CHANGES_REQUESTED", "route", "DESIGN", "comment", "AC sai"))))
                .andExpect(status().isAccepted());
        ArgumentCaptor<ReviewResult> review = ArgumentCaptor.forClass(ReviewResult.class);
        verify(workflows).reviewResult(eq(jobId.toString()), review.capture());
        assertThat(review.getValue().route()).isEqualTo(ReviewRoute.DESIGN);
        assertThat(review.getValue().source()).isEqualTo("web-app");

        mvc.perform(authed(post(base + "/resolve-blocked"), admin).content(body(Map.of("action", "RETRY", "guidance", "g"))))
                .andExpect(status().isAccepted());
        verify(workflows).resolveBlocked(eq(jobId.toString()), any(ResolveBlocked.class));

        // Chỉ người start hoặc admin được hủy.
        mvc.perform(authed(post(base + "/cancel"), reviewer)).andExpect(status().isForbidden());
        mvc.perform(authed(post(base + "/cancel"), member).content(body(Map.of("reason", "đổi ý"))))
                .andExpect(status().isAccepted());
        verify(workflows).cancel(jobId.toString(), new CancelRequest(member.userId().toString(), "đổi ý"));

        var kinds = json(mvc.perform(authed(get(base + "/history"), admin)).andReturn()).findValuesAsText("kind");
        assertThat(kinds).containsExactly("STARTED", "APPROVE_DOCUMENTS", "REVIEW_RESULT", "RESOLVE_BLOCKED", "CANCEL");
    }

    @Test
    void liveStatusIsSyncedIntoDbWithDocumentVersions() throws Exception {
        Session admin = signup();
        connectAll(admin);
        UUID jobId = startJob(admin, createProject(admin));
        String id = jobId.toString();
        var outputs = List.of(
                new ArtifactRef("1.1", null, "aidlc-docs/inception/intent-statement.md", "k/1", "abc", 1),
                new ArtifactRef("1.1", null, "aidlc-docs/inception/intent-statement.md", "k/2", "def", 2));
        when(workflows.queryStatus(id)).thenReturn(Optional.of(new JobStatus(id, JobState.AWAITING_DOCUMENT_APPROVAL,
                JobPhase.REQUIREMENT_GATHERING, null, List.of("1.1"), List.of(), 1, List.of(), null, outputs,
                new JobLinks(Map.of("intent", "https://wiki/1"), "SHOP-1", Map.of(), null, null), null, null)));

        mvc.perform(authed(get("/api/orgs/" + admin.orgId() + "/jobs/" + jobId), admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.state").value("AWAITING_DOCUMENT_APPROVAL"))
                .andExpect(jsonPath("$.documentRevision").value(1))
                .andExpect(jsonPath("$.links.jiraEpic").value("SHOP-1"))
                .andExpect(jsonPath("$.live.completedSteps[0]").value("1.1"));
        // Gọi lại không nhân đôi phiên bản tài liệu.
        mvc.perform(authed(get("/api/orgs/" + admin.orgId() + "/jobs/" + jobId), admin)).andExpect(status().isOk());

        var docs = json(mvc.perform(authed(get("/api/orgs/" + admin.orgId() + "/jobs/" + jobId + "/documents"), admin)).andReturn());
        assertThat(docs).hasSize(2);
        assertThat(docs.findValuesAsText("objectKey")).containsExactly("k/1", "k/2");

        // Workflow kết thúc: synchronizer ghi trạng thái cuối, job không còn chạy.
        when(workflows.queryStatus(id)).thenReturn(Optional.empty());
        when(workflows.closedResult(id)).thenReturn(Optional.of(new JobResult(JobState.CANCELLED, null, null, "cancelled by user")));
        sync.sync(jobId);
        mvc.perform(authed(get("/api/orgs/" + admin.orgId() + "/jobs/" + jobId), admin))
                .andExpect(jsonPath("$.state").value("CANCELLED"))
                .andExpect(jsonPath("$.failureReason").value("cancelled by user"))
                .andExpect(jsonPath("$.endedAt").isNotEmpty())
                .andExpect(jsonPath("$.links.jiraEpic").value("SHOP-1"));
        mvc.perform(authed(post("/api/orgs/" + admin.orgId() + "/jobs/" + jobId + "/approve"), admin)
                        .content(body(Map.of("documentRevision", 1))))
                .andExpect(status().isConflict());

        // Cycle mới được start sau khi job trước kết thúc.
        var job = json(mvc.perform(get("/api/orgs/" + admin.orgId() + "/jobs/" + jobId).header("Authorization", admin.bearer())).andReturn());
        UUID projectId = UUID.fromString(job.get("projectId").asText());
        var next = json(mvc.perform(authed(post("/api/orgs/" + admin.orgId() + "/projects/" + projectId + "/jobs"), admin)
                        .content(body(Map.of("intent", "cycle 2"))))
                .andExpect(status().isCreated()).andReturn());
        assertThat(next.get("cycle").asInt()).isEqualTo(2);
    }

    @Test
    void jobsOfOtherOrgsAreInvisible() throws Exception {
        Session a = signup();
        connectAll(a);
        UUID jobId = startJob(a, createProject(a));
        Session b = signup();
        mvc.perform(authed(get("/api/orgs/" + b.orgId() + "/jobs/" + jobId), b)).andExpect(status().isNotFound());
        mvc.perform(authed(get("/api/orgs/" + a.orgId() + "/jobs/" + jobId), b)).andExpect(status().isNotFound());
    }
}
