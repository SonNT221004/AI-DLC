package com.aidlc.backend.connection.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.aidlc.backend.IntegrationTestBase;
import com.aidlc.backend.connection.api.ConnectionApi;
import com.aidlc.contracts.connection.ConnectionProvider;
import com.aidlc.contracts.connection.ConnectionSecrets;
import com.aidlc.shared.secrets.SecretStore;
import java.net.URI;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.web.util.UriComponentsBuilder;

class ConnectionFlowIT extends IntegrationTestBase {

    @Autowired
    SecretStore secrets;

    @Autowired
    ConnectionApi connections;

    @Test
    void fakeOAuthStoresTokenInSecretStoreAndOnlyRefInDb() throws Exception {
        Session admin = signup();
        var view = connect(admin, "ATLASSIAN");

        String path = ConnectionSecrets.path(admin.orgId().toString(), ConnectionProvider.ATLASSIAN);
        assertThat(view.get("status").asText()).isEqualTo("CONNECTED");
        assertThat(view.get("secretRef").asText()).isEqualTo(path);
        assertThat(view.toString()).doesNotContain("access_token").doesNotContain("fake-token");

        var secret = secrets.get(path).orElseThrow();
        assertThat(secret).containsKey(ConnectionSecrets.ACCESS_TOKEN).containsEntry(ConnectionSecrets.MODE, "fake");
        assertThat(connections.isConnected(admin.orgId(), ConnectionProvider.ATLASSIAN)).isTrue();
        assertThat(connections.isConnected(admin.orgId(), ConnectionProvider.GITHUB)).isFalse();

        mvc.perform(authed(delete("/api/orgs/" + admin.orgId() + "/connections/ATLASSIAN"), admin))
                .andExpect(status().isNoContent());
        assertThat(secrets.get(path)).isEmpty();
        assertThat(connections.isConnected(admin.orgId(), ConnectionProvider.ATLASSIAN)).isFalse();
    }

    @Test
    void stateIsSingleUse() throws Exception {
        Session admin = signup();
        var auth = json(mvc.perform(authed(post("/api/orgs/" + admin.orgId() + "/connections/GITHUB/authorize"), admin))
                .andExpect(status().isOk()).andReturn());
        URI consent = URI.create(auth.get("authorizationUrl").asText());
        String redirect = mvc.perform(get(consent.getPath() + "?" + consent.getRawQuery()))
                .andReturn().getResponse().getHeader(HttpHeaders.LOCATION);
        var q = UriComponentsBuilder.fromUriString(redirect).build().getQueryParams();

        mvc.perform(get("/api/connections/oauth/callback").param("code", q.getFirst("code")).param("state", q.getFirst("state")))
                .andExpect(status().isOk());
        mvc.perform(get("/api/connections/oauth/callback").param("code", q.getFirst("code")).param("state", q.getFirst("state")))
                .andExpect(status().isBadRequest());
    }

    @Test
    void unknownStateAndProviderErrorAreRejected() throws Exception {
        mvc.perform(get("/api/connections/oauth/callback").param("code", "x").param("state", "nope"))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/api/connections/oauth/callback").param("error", "access_denied").param("state", "nope"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void fakeAuthorizeRejectsForeignRedirect() throws Exception {
        mvc.perform(get(FakeOAuthClient.AUTHORIZE_PATH).param("state", "s").param("redirect_uri", "https://evil.example/cb"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void onlyAdminsConnect() throws Exception {
        Session admin = signup();
        Session member = addMember(admin, "MEMBER");
        mvc.perform(authed(post("/api/orgs/" + admin.orgId() + "/connections/GITHUB/authorize"), member))
                .andExpect(status().isForbidden());
        mvc.perform(authed(get("/api/orgs/" + admin.orgId() + "/connections"), member))
                .andExpect(status().isOk());
    }
}
