package com.aidlc.shared.secrets;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.vault.authentication.TokenAuthentication;
import org.springframework.vault.client.VaultEndpoint;
import org.springframework.vault.core.VaultTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.vault.VaultContainer;

@Testcontainers
class VaultSecretStoreTest {

    private static final String TOKEN = "test-root";

    @Container
    static final VaultContainer<?> VAULT = new VaultContainer<>("hashicorp/vault:1.18").withVaultToken(TOKEN);

    private VaultTemplate template;
    private VaultSecretStore store;

    @BeforeEach
    void setUp() {
        template = new VaultTemplate(VaultEndpoint.from(URI.create(VAULT.getHttpHostAddress())), new TokenAuthentication(TOKEN));
        store = new VaultSecretStore(template, "secret", "aidlc");
    }

    @Test
    void putGetDeleteUnderPrefix() {
        store.put("orgs/o1/connections/atlassian", Map.of("access_token", "t1", "cloud_id", "c1"));

        assertThat(store.get("orgs/o1/connections/atlassian"))
                .contains(Map.of("access_token", "t1", "cloud_id", "c1"));
        assertThat(template.read("secret/data/aidlc/orgs/o1/connections/atlassian")).isNotNull();

        store.put("orgs/o1/connections/atlassian", Map.of("access_token", "t2"));
        assertThat(store.get("orgs/o1/connections/atlassian")).contains(Map.of("access_token", "t2"));

        store.delete("orgs/o1/connections/atlassian");
        assertThat(store.get("orgs/o1/connections/atlassian")).isEmpty();
        assertThat(template.read("secret/metadata/aidlc/orgs/o1/connections/atlassian"))
                .as("metadata removed: no versions left").isNull();
    }

    @Test
    void missingPathIsEmpty() {
        assertThat(store.get("orgs/none/connections/github")).isEmpty();
        store.delete("orgs/none/connections/github");
    }
}
