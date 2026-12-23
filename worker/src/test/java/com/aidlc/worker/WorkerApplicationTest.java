package com.aidlc.worker;

import static org.assertj.core.api.Assertions.assertThat;

import com.aidlc.integrations.IntegrationClients;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

@SpringBootTest(properties = {"aidlc.secrets.backend=memory", "aidlc.storage.backend=memory", "aidlc.worker.enabled=false"})
class WorkerApplicationTest {

    @Autowired
    IntegrationClients integrations;

    @Test
    void contextLoadsWithFakeIntegrationsByDefault() {
        assertThat(integrations.mode()).isEqualTo("fake");
    }
}
