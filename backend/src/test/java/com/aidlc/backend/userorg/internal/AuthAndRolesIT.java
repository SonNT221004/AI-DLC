package com.aidlc.backend.userorg.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.aidlc.backend.IntegrationTestBase;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;

class AuthAndRolesIT extends IntegrationTestBase {

    @Test
    void signupIssuesTokenWithOrgAndRole() throws Exception {
        Session admin = signup();
        mvc.perform(authed(get("/api/me"), admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.userId").value(admin.userId().toString()))
                .andExpect(jsonPath("$.orgId").value(admin.orgId().toString()))
                .andExpect(jsonPath("$.role").value("ADMIN"));
    }

    @Test
    void jwksIsPublicAndTokensAreRequiredElsewhere() throws Exception {
        mvc.perform(get("/api/auth/jwks.json")).andExpect(status().isOk())
                .andExpect(jsonPath("$.keys[0].kty").value("RSA"))
                .andExpect(jsonPath("$.keys[0].d").doesNotExist());
        mvc.perform(get("/api/me")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/me").header("Authorization", "Bearer not-a-jwt")).andExpect(status().isUnauthorized());
    }

    @Test
    void wrongPasswordIsRejected() throws Exception {
        Session admin = signup();
        mvc.perform(post("/api/auth/token").contentType(MediaType.APPLICATION_JSON)
                        .content(body(Map.of("email", admin.email(), "password", "wrong-password"))))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void duplicateEmailIsConflict() throws Exception {
        Session admin = signup();
        mvc.perform(post("/api/signup").contentType(MediaType.APPLICATION_JSON)
                        .content(body(Map.of("orgName", "x", "email", admin.email().toUpperCase(),
                                "displayName", "x", "password", "password-123"))))
                .andExpect(status().isConflict());
    }

    @Test
    void otherOrgLooksLikeNotFound() throws Exception {
        Session a = signup();
        Session b = signup();
        mvc.perform(authed(get("/api/orgs/" + b.orgId()), a)).andExpect(status().isNotFound());
        mvc.perform(authed(get("/api/orgs/" + b.orgId() + "/members"), a)).andExpect(status().isNotFound());
    }

    @Test
    void onlyAdminsManageMembersAndQuota() throws Exception {
        Session admin = signup();
        Session member = addMember(admin, "MEMBER");
        Session reviewer = addMember(admin, "REVIEWER");

        mvc.perform(authed(post("/api/orgs/" + admin.orgId() + "/members"), member)
                        .content(body(Map.of("email", unique("x") + "@example.com", "role", "MEMBER"))))
                .andExpect(status().isForbidden());
        mvc.perform(authed(put("/api/orgs/" + admin.orgId() + "/quota"), reviewer)
                        .content(body(Map.of("maxActiveJobs", 9, "maxJobsPerMonth", 9))))
                .andExpect(status().isForbidden());

        mvc.perform(authed(put("/api/orgs/" + admin.orgId() + "/quota"), admin)
                        .content(body(Map.of("maxActiveJobs", 1, "maxJobsPerMonth", 2))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.maxActiveJobs").value(1));

        var members = json(mvc.perform(authed(get("/api/orgs/" + admin.orgId() + "/members"), member))
                .andExpect(status().isOk()).andReturn());
        assertThat(members).hasSize(3);
    }

    @Test
    void lastAdminCannotBeRemoved() throws Exception {
        Session admin = signup();
        mvc.perform(authed(delete("/api/orgs/" + admin.orgId() + "/members/" + admin.userId()), admin))
                .andExpect(status().isConflict());
    }
}
