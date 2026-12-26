package com.aidlc.backend;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.aidlc.backend.project.internal.JobWorkflowGateway;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.URI;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.web.util.UriComponentsBuilder;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.containers.RabbitMQContainer;

/**
 * Nền cho integration test: Postgres + RabbitMQ thật (Testcontainers, dùng chung cho mọi test),
 * Temporal được thay bằng mock {@link JobWorkflowGateway}. Mỗi test tự tạo org riêng nên không cần dọn dữ liệu.
 */
@SpringBootTest(properties = {
        "aidlc.secrets.backend=memory",
        "aidlc.storage.backend=memory",
        "aidlc.scheduling.enabled=false",
        "aidlc.jobs.sync-enabled=false",
        "aidlc.connections.mode=fake",
        "aidlc.connections.public-base-url=http://localhost:8080",
        "aidlc.github.webhook-secret=" + IntegrationTestBase.WEBHOOK_SECRET,
        "aidlc.notification.retry-delay=PT0.3S",
        "aidlc.notification.max-retries=2"
})
@AutoConfigureMockMvc
public abstract class IntegrationTestBase {

    public static final String WEBHOOK_SECRET = "test-webhook-secret";

    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine")
            .withDatabaseName("aidlc").withUsername("aidlc").withPassword("aidlc")
            .withInitScript("init-schemas.sql");
    static final RabbitMQContainer RABBIT = new RabbitMQContainer("rabbitmq:3.13-management-alpine");

    static {
        POSTGRES.start();
        RABBIT.start();
    }

    @DynamicPropertySource
    static void containers(DynamicPropertyRegistry r) {
        r.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        r.add("spring.datasource.username", POSTGRES::getUsername);
        r.add("spring.datasource.password", POSTGRES::getPassword);
        r.add("spring.rabbitmq.host", RABBIT::getHost);
        r.add("spring.rabbitmq.port", RABBIT::getAmqpPort);
        r.add("spring.rabbitmq.username", RABBIT::getAdminUsername);
        r.add("spring.rabbitmq.password", RABBIT::getAdminPassword);
    }

    @Autowired
    protected MockMvc mvc;

    @Autowired
    protected ObjectMapper mapper;

    @MockitoBean
    protected JobWorkflowGateway workflows;

    /** Một người dùng đã đăng nhập trong một org. */
    public record Session(UUID orgId, UUID userId, String email, String token) {
        public String bearer() {
            return "Bearer " + token;
        }
    }

    protected static String unique(String prefix) {
        return prefix + "-" + UUID.randomUUID().toString().substring(0, 8);
    }

    /** Tạo org mới; người tạo là ADMIN. */
    protected Session signup() throws Exception {
        String email = unique("admin") + "@example.com";
        JsonNode res = json(mvc.perform(post("/api/signup").contentType(MediaType.APPLICATION_JSON)
                        .content(body(Map.of("orgName", unique("org"), "email", email,
                                "displayName", "Admin", "password", "password-123"))))
                .andExpect(status().isCreated()).andReturn());
        UUID orgId = UUID.fromString(res.get("orgId").asText());
        return login(orgId, UUID.fromString(res.get("userId").asText()), email);
    }

    /** Admin thêm thành viên với role cho trước, rồi đăng nhập bằng thành viên đó. */
    protected Session addMember(Session admin, String role) throws Exception {
        String email = unique(role.toLowerCase()) + "@example.com";
        JsonNode res = json(mvc.perform(authed(post("/api/orgs/" + admin.orgId() + "/members"), admin)
                        .content(body(Map.of("email", email, "displayName", role, "password", "password-123", "role", role))))
                .andExpect(status().isCreated()).andReturn());
        return login(admin.orgId(), UUID.fromString(res.get("userId").asText()), email);
    }

    private Session login(UUID orgId, UUID userId, String email) throws Exception {
        JsonNode token = json(mvc.perform(post("/api/auth/token").contentType(MediaType.APPLICATION_JSON)
                        .content(body(Map.of("email", email, "password", "password-123"))))
                .andExpect(status().isOk()).andReturn());
        return new Session(orgId, userId, email, token.get("accessToken").asText());
    }

    /** Chạy trọn luồng OAuth fake: authorize → trang đồng ý fake → callback. */
    protected JsonNode connect(Session admin, String provider) throws Exception {
        JsonNode auth = json(mvc.perform(authed(post("/api/orgs/" + admin.orgId() + "/connections/" + provider + "/authorize"), admin))
                .andExpect(status().isOk()).andReturn());
        URI consent = URI.create(auth.get("authorizationUrl").asText());
        String redirect = mvc.perform(get(consent.getPath() + "?" + consent.getRawQuery()))
                .andExpect(status().isFound()).andReturn().getResponse().getHeader(HttpHeaders.LOCATION);
        var callback = UriComponentsBuilder.fromUriString(redirect).build();
        return json(mvc.perform(get(callback.getPath())
                        .param("code", callback.getQueryParams().getFirst("code"))
                        .param("state", callback.getQueryParams().getFirst("state")))
                .andExpect(status().isOk()).andReturn());
    }

    protected void connectAll(Session admin) throws Exception {
        connect(admin, "ATLASSIAN");
        connect(admin, "GITHUB");
    }

    protected MockHttpServletRequestBuilder authed(MockHttpServletRequestBuilder req, Session s) {
        return req.header(HttpHeaders.AUTHORIZATION, s.bearer()).contentType(MediaType.APPLICATION_JSON);
    }

    protected String body(Object value) throws Exception {
        return mapper.writeValueAsString(value);
    }

    protected JsonNode json(MvcResult result) throws Exception {
        return mapper.readTree(result.getResponse().getContentAsString());
    }
}
