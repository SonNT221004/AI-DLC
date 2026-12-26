package com.aidlc.gateway;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.anyRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.matching;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathMatching;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;
import static org.assertj.core.api.Assertions.assertThat;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jose.jwk.source.ImmutableJWKSet;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/** Gateway thật (Netty) + backend giả (WireMock, phục vụ JWKS) + Redis thật (rate limit). */
@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class GatewayIT {

    static final String KID = "test-1";
    static final RSAKey KEY = rsa(KID);
    /** Khóa khác nhưng cùng kid: chữ ký sai. */
    static final RSAKey FORGED = rsa(KID);

    static final WireMockServer backend = new WireMockServer(options().dynamicPort());

    static {
        backend.start();
    }

    @Container
    static final GenericContainer<?> redis = new GenericContainer<>("redis:7-alpine").withExposedPorts(6379);

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry r) {
        r.add("BACKEND_URL", backend::baseUrl);
        r.add("aidlc.gateway.jwks-uri", () -> backend.baseUrl() + "/api/auth/jwks.json");
        r.add("spring.data.redis.host", redis::getHost);
        r.add("spring.data.redis.port", () -> redis.getMappedPort(6379));
        r.add("AIDLC_RATE_API_REPLENISH", () -> 1);
        r.add("AIDLC_RATE_API_BURST", () -> 3);
        r.add("AIDLC_RATE_AUTH_REPLENISH", () -> 1);
        r.add("AIDLC_RATE_AUTH_BURST", () -> 2);
    }

    @AfterAll
    static void stopBackend() {
        backend.stop();
    }

    @Autowired
    WebTestClient client;

    @BeforeEach
    void stubBackend() {
        backend.resetAll();
        backend.stubFor(get("/api/auth/jwks.json").willReturn(aResponse()
                .withHeader("Content-Type", "application/json")
                .withBody(new JWKSet(KEY.toPublicJWK()).toString())));
        backend.stubFor(get(urlPathMatching("/api/orgs/.*")).willReturn(aResponse()
                .withHeader("Content-Type", "application/json").withBody("{\"ok\":true}")));
        backend.stubFor(post("/api/auth/token").willReturn(aResponse()
                .withHeader("Content-Type", "application/json").withBody("{\"token\":\"t\"}")));
        backend.stubFor(post("/api/webhooks/github").willReturn(aResponse().withStatus(202)));
    }

    // --- JWT ---

    @Test
    void validTokenIsForwardedWithAuthorizationAndRequestId() {
        String token = token(KEY, UUID.randomUUID().toString(), "aidlc", Instant.now().plus(1, ChronoUnit.HOURS));
        client.get().uri("/api/orgs/o1/projects").header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                .exchange()
                .expectStatus().isOk()
                .expectHeader().exists(RequestIdFilter.HEADER)
                .expectBody().json("{\"ok\":true}");
        backend.verify(getRequestedFor(urlPathEqualTo("/api/orgs/o1/projects"))
                .withHeader(HttpHeaders.AUTHORIZATION, equalTo("Bearer " + token))
                .withHeader(RequestIdFilter.HEADER, matching("[0-9a-f-]{36}")));
    }

    @Test
    void missingForgedExpiredOrForeignTokensAreRejectedBeforeTheBackend() {
        Instant later = Instant.now().plus(1, ChronoUnit.HOURS);
        String sub = UUID.randomUUID().toString();
        List<String> bad = List.of(
                token(FORGED, sub, "aidlc", later),
                token(KEY, sub, "aidlc", Instant.now().minus(10, ChronoUnit.MINUTES)),
                token(KEY, sub, "someone-else", later),
                "not-a-jwt");

        client.get().uri("/api/orgs/o1/projects").exchange()
                .expectStatus().isUnauthorized()
                .expectHeader().valueEquals(HttpHeaders.WWW_AUTHENTICATE, "Bearer")
                .expectHeader().exists(RequestIdFilter.HEADER)
                .expectBody().jsonPath("$.error").isEqualTo("unauthorized");
        for (String t : bad) {
            client.get().uri("/api/orgs/o1/projects").header(HttpHeaders.AUTHORIZATION, "Bearer " + t)
                    .exchange().expectStatus().isUnauthorized();
        }
        backend.verify(0, anyRequestedFor(urlPathMatching("/api/orgs/.*")));
    }

    @Test
    void rotatedKeyWithNewKidIsPickedUpFromJwks() {
        String sub = UUID.randomUUID().toString();
        Instant later = Instant.now().plus(1, ChronoUnit.HOURS);
        // JWKS đã được cache với KEY.
        client.get().uri("/api/orgs/o1/projects").header(HttpHeaders.AUTHORIZATION, "Bearer " + token(KEY, sub, "aidlc", later))
                .exchange().expectStatus().isOk();

        // Backend khởi động lại với khóa mới, kid mới (D-M8.10).
        RSAKey rotated = rsa("test-2");
        backend.stubFor(get("/api/auth/jwks.json").willReturn(aResponse()
                .withHeader("Content-Type", "application/json")
                .withBody(new JWKSet(rotated.toPublicJWK()).toString())));
        client.get().uri("/api/orgs/o1/projects").header(HttpHeaders.AUTHORIZATION, "Bearer " + token(rotated, sub, "aidlc", later))
                .exchange().expectStatus().isOk();
    }

    @Test
    void publicPathsAndWebhooksPassWithoutToken() {
        client.get().uri("/api/auth/jwks.json").exchange()
                .expectStatus().isOk()
                .expectBody().jsonPath("$.keys[0].kid").isEqualTo(KID);

        String payload = "{\"action\":\"closed\",\"pull_request\":{\"merged\":true}}";
        client.post().uri("/api/webhooks/github")
                .contentType(MediaType.APPLICATION_JSON)
                .header("X-Hub-Signature-256", "sha256=abc")
                .header("X-GitHub-Event", "pull_request")
                .bodyValue(payload)
                .exchange()
                .expectStatus().isEqualTo(HttpStatus.ACCEPTED);
        // Body tới backend nguyên vẹn từng byte (HMAC tính trên body).
        backend.verify(postRequestedFor(urlPathEqualTo("/api/webhooks/github"))
                .withHeader("X-Hub-Signature-256", equalTo("sha256=abc"))
                .withRequestBody(equalTo(payload)));
    }

    // --- Rate limit ---

    @Test
    void usersHaveSeparateBucketsAndExcessGets429() {
        String alice = token(KEY, UUID.randomUUID().toString(), "aidlc", Instant.now().plus(1, ChronoUnit.HOURS));
        String bob = token(KEY, UUID.randomUUID().toString(), "aidlc", Instant.now().plus(1, ChronoUnit.HOURS));

        List<Integer> statuses = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            statuses.add(client.get().uri("/api/orgs/o1/jobs").header(HttpHeaders.AUTHORIZATION, "Bearer " + alice)
                    .exchange().returnResult(String.class).getStatus().value());
        }
        assertThat(statuses.subList(0, 3)).containsOnly(200);
        assertThat(statuses).contains(429);

        client.get().uri("/api/orgs/o1/jobs").header(HttpHeaders.AUTHORIZATION, "Bearer " + bob)
                .exchange()
                .expectStatus().isOk()
                .expectHeader().exists("X-RateLimit-Remaining");
    }

    @Test
    void tokenEndpointIsLimitedPerIp() {
        List<Integer> statuses = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            statuses.add(client.post().uri("/api/auth/token").contentType(MediaType.APPLICATION_JSON)
                    .bodyValue("{}").exchange().returnResult(String.class).getStatus().value());
        }
        assertThat(statuses.get(0)).isEqualTo(200);
        assertThat(statuses).contains(429);
    }

    // --- CORS, request id ---

    @Test
    void corsPreflightIsAnsweredByTheGateway() {
        client.method(HttpMethod.OPTIONS).uri("/api/orgs/o1/jobs")
                .header(HttpHeaders.ORIGIN, "http://localhost:3000")
                .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "POST")
                .header(HttpHeaders.ACCESS_CONTROL_REQUEST_HEADERS, "authorization,content-type")
                .exchange()
                .expectStatus().isOk()
                .expectHeader().valueEquals(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, "http://localhost:3000");
        client.method(HttpMethod.OPTIONS).uri("/api/orgs/o1/jobs")
                .header(HttpHeaders.ORIGIN, "http://evil.example")
                .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "POST")
                .exchange()
                .expectStatus().isForbidden();
        backend.verify(0, anyRequestedFor(anyUrl()).withHeader(HttpHeaders.ORIGIN, matching(".*")));

        String token = token(KEY, UUID.randomUUID().toString(), "aidlc", Instant.now().plus(1, ChronoUnit.HOURS));
        client.get().uri("/api/orgs/o1/projects").header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                .header(HttpHeaders.ORIGIN, "http://localhost:3000")
                .exchange()
                .expectStatus().isOk()
                .expectHeader().valueEquals(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, "http://localhost:3000");
    }

    @Test
    void clientRequestIdIsKeptWhenValidAndReplacedOtherwise() {
        String token = token(KEY, UUID.randomUUID().toString(), "aidlc", Instant.now().plus(1, ChronoUnit.HOURS));
        client.get().uri("/api/orgs/o1/projects").header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                .header(RequestIdFilter.HEADER, "client-req-42")
                .exchange()
                .expectHeader().valueEquals(RequestIdFilter.HEADER, "client-req-42");
        backend.verify(getRequestedFor(urlPathEqualTo("/api/orgs/o1/projects"))
                .withHeader(RequestIdFilter.HEADER, equalTo("client-req-42")));

        String replaced = client.get().uri("/api/orgs/o1/projects").header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                .header(RequestIdFilter.HEADER, "bad id <script>")
                .exchange()
                .returnResult(String.class).getResponseHeaders().getFirst(RequestIdFilter.HEADER);
        assertThat(replaced).matches("[0-9a-f-]{36}");
    }

    // --- helpers ---

    static String token(RSAKey key, String sub, String issuer, Instant expiresAt) {
        var encoder = new NimbusJwtEncoder(new ImmutableJWKSet<>(new JWKSet(key)));
        var claims = JwtClaimsSet.builder()
                .issuer(issuer)
                .subject(sub)
                .issuedAt(expiresAt.minus(1, ChronoUnit.HOURS))
                .expiresAt(expiresAt)
                .claim("org", UUID.randomUUID().toString())
                .claim("role", "ADMIN")
                .build();
        var header = JwsHeader.with(SignatureAlgorithm.RS256).keyId(key.getKeyID()).build();
        return encoder.encode(JwtEncoderParameters.from(header, claims)).getTokenValue();
    }

    static RSAKey rsa(String kid) {
        try {
            return new RSAKeyGenerator(2048).keyID(kid).generate();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
