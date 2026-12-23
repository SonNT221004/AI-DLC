package com.aidlc.backend;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;

/** Context khởi động đủ: Flyway từng module chạy, JPA validate khớp schema, RabbitMQ topology khai báo được. */
class BackendApplicationTest extends IntegrationTestBase {

    @Test
    void contextLoadsAndHealthIsUp() throws Exception {
        mvc.perform(get("/actuator/health")).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("UP"));
    }
}
