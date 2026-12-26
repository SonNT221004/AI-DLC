package com.aidlc.backend.project.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.aidlc.backend.IntegrationTestBase;
import com.aidlc.contracts.workflow.ArtifactRef;
import com.aidlc.contracts.workflow.JobLinks;
import com.aidlc.contracts.workflow.JobPhase;
import com.aidlc.contracts.workflow.JobState;
import com.aidlc.contracts.workflow.JobStatus;
import com.aidlc.shared.storage.ObjectStore;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** Link tải và nội dung tài liệu (object store bộ nhớ: không có pre-signed URL → URL nội dung của backend). */
class DocumentDownloadIT extends IntegrationTestBase {

    static final String PATH = "aidlc-docs/inception/requirements.md";

    @Autowired
    ObjectStore store;

    /** Job có 2 phiên bản của {@link #PATH}, nội dung nằm trong object store. */
    UUID jobWithDocuments(Session admin) throws Exception {
        connectAll(admin);
        var project = json(mvc.perform(authed(post("/api/orgs/" + admin.orgId() + "/projects"), admin)
                        .content(body(JobLifecycleIT.projectBody(unique("docs")))))
                .andExpect(status().isCreated()).andReturn());
        var job = json(mvc.perform(authed(post("/api/orgs/" + admin.orgId() + "/projects/" + project.get("id").asText()
                        + "/jobs"), admin).content(body(Map.of("intent", "x"))))
                .andExpect(status().isCreated()).andReturn());
        UUID jobId = UUID.fromString(job.get("id").asText());
        String k1 = "jobs/" + jobId + "/v1/" + PATH;
        String k2 = "jobs/" + jobId + "/v2/" + PATH;
        store.put(k1, "# Yêu cầu v1".getBytes(StandardCharsets.UTF_8), "text/markdown");
        store.put(k2, "# Yêu cầu v2".getBytes(StandardCharsets.UTF_8), "text/markdown");
        when(workflows.queryStatus(jobId.toString())).thenReturn(Optional.of(new JobStatus(jobId.toString(),
                JobState.AWAITING_DOCUMENT_APPROVAL, JobPhase.REQUIREMENT_GATHERING, null, List.of("2.3"), List.of(), 1,
                List.of(), null, List.of(new ArtifactRef("2.3", null, PATH, k1, "a", 1),
                        new ArtifactRef("2.3", null, PATH, k2, "b", 2)),
                JobLinks.empty(), null, null)));
        // GET job đồng bộ trạng thái live → ghi document_version.
        mvc.perform(authed(get("/api/orgs/" + admin.orgId() + "/jobs/" + jobId), admin)).andExpect(status().isOk());
        return jobId;
    }

    @Test
    void linkFallsBackToBackendContentUrlAndContentServesTheRequestedVersion() throws Exception {
        Session admin = signup();
        UUID jobId = jobWithDocuments(admin);
        String base = "/api/orgs/" + admin.orgId() + "/jobs/" + jobId + "/documents";

        var link = json(mvc.perform(authed(get(base + "/link").param("path", PATH), admin))
                .andExpect(status().isOk()).andReturn());
        assertThat(link.get("version").asInt()).isEqualTo(2);
        assertThat(link.get("direct").asBoolean()).isFalse();
        assertThat(link.get("expiresAt").isNull()).isTrue();
        assertThat(link.get("url").asText()).isEqualTo(base + "/content?path=aidlc-docs/inception/requirements.md&version=2");

        mvc.perform(authed(get(base + "/content").param("path", PATH), admin))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Type", "text/markdown;charset=UTF-8"))
                .andExpect(header().string("X-Document-Version", "2"))
                .andExpect(content().string("# Yêu cầu v2"));
        mvc.perform(authed(get(base + "/content").param("path", PATH).param("version", "1"), admin))
                .andExpect(status().isOk())
                .andExpect(content().string("# Yêu cầu v1"));
        mvc.perform(authed(get(base + "/link").param("path", PATH).param("version", "1"), admin))
                .andExpect(jsonPath("$.version").value(1));
    }

    @Test
    void unknownDocumentsAndOtherOrgsAreNotFoundAndTokenIsRequired() throws Exception {
        Session admin = signup();
        UUID jobId = jobWithDocuments(admin);
        String base = "/api/orgs/" + admin.orgId() + "/jobs/" + jobId + "/documents";

        mvc.perform(authed(get(base + "/link").param("path", "aidlc-docs/nope.md"), admin)).andExpect(status().isNotFound());
        mvc.perform(authed(get(base + "/link").param("path", PATH).param("version", "9"), admin))
                .andExpect(status().isNotFound());
        mvc.perform(get(base + "/content").param("path", PATH)).andExpect(status().isUnauthorized());

        // Org khác: không thấy job (404), dù biết đúng id và đường dẫn.
        Session other = signup();
        mvc.perform(authed(get("/api/orgs/" + other.orgId() + "/jobs/" + jobId + "/documents/link").param("path", PATH),
                other)).andExpect(status().isNotFound());
        mvc.perform(authed(get(base + "/link").param("path", PATH), other)).andExpect(status().isNotFound());
    }

    @Test
    void downloadNamesAndContentTypes() {
        assertThat(DocumentDownloads.contentType("a/b.json")).isEqualTo("application/json");
        assertThat(DocumentDownloads.contentType("tests/bdd/features/unit-1.feature")).startsWith("text/plain");
        assertThat(DocumentDownloads.contentType("x.bin")).isEqualTo("application/octet-stream");
    }
}
