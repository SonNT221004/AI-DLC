package com.aidlc.backend.project.internal;

import com.aidlc.backend.platform.web.ApiException;
import com.aidlc.contracts.workflow.signal.ReviewDecision;
import com.aidlc.contracts.workflow.signal.ReviewResult;
import com.aidlc.contracts.workflow.signal.ReviewRoute;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.InvalidKeyException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

/**
 * GitHub webhook → signal {@code reviewResult}. Endpoint public; xác thực bằng chữ ký HMAC.
 * <ul>
 *   <li>{@code pull_request} closed + merged → APPROVED</li>
 *   <li>{@code pull_request} closed, không merge → ABANDON</li>
 *   <li>{@code pull_request_review} submitted, state changes_requested → CHANGES_REQUESTED,
 *       route DESIGN nếu PR có label {@value #DESIGN_LABEL}, ngược lại CODE</li>
 * </ul>
 * Job lấy từ branch {@code aidlc/<jobId>}. Event khác được nhận (202) nhưng bỏ qua.
 */
@RestController
class GitHubWebhookController {

    static final String PATH = "/api/webhooks/github";
    static final String DESIGN_LABEL = "aidlc:design-change";
    static final String BRANCH_PREFIX = "aidlc/";

    private static final Logger log = LoggerFactory.getLogger(GitHubWebhookController.class);

    private final JobService jobs;
    private final ObjectMapper mapper;
    private final ProjectProperties props;

    GitHubWebhookController(JobService jobs, ObjectMapper mapper, ProjectProperties props) {
        this.jobs = jobs;
        this.mapper = mapper;
        this.props = props;
    }

    @PostMapping(PATH)
    ResponseEntity<Map<String, Object>> receive(
            @RequestHeader(name = "X-GitHub-Event", required = false) String event,
            @RequestHeader(name = "X-GitHub-Delivery", required = false) String deliveryId,
            @RequestHeader(name = "X-Hub-Signature-256", required = false) String signature,
            @RequestBody byte[] body) {
        if (!verify(props.github().webhookSecret(), body, signature)) {
            throw ApiException.unauthorized("invalid webhook signature");
        }
        if (deliveryId == null || deliveryId.isBlank()) {
            throw ApiException.badRequest("missing X-GitHub-Delivery");
        }
        JsonNode payload;
        try {
            payload = mapper.readTree(body);
        } catch (IOException e) {
            throw ApiException.badRequest("invalid JSON payload");
        }
        Optional<Parsed> parsed = parse(event, payload);
        if (parsed.isEmpty()) {
            return accepted("ignored", null);
        }
        Parsed p = parsed.get();
        var signal = new ReviewResult(p.decision(), p.route(), p.reviewer(), p.comment(), List.of(), "github", deliveryId);
        boolean sent = jobs.reviewFromWebhook(p.jobId(), signal);
        log.info("github {} delivery {} job {} → {} ({})", event, deliveryId, p.jobId(), p.decision(),
                sent ? "signalled" : "skipped");
        return accepted(sent ? "signalled" : "skipped", p.jobId());
    }

    private static ResponseEntity<Map<String, Object>> accepted(String result, UUID jobId) {
        return ResponseEntity.status(HttpStatus.ACCEPTED)
                .body(jobId == null ? Map.of("result", result) : Map.of("result", result, "jobId", jobId));
    }

    record Parsed(UUID jobId, ReviewDecision decision, ReviewRoute route, String reviewer, String comment) {
    }

    static Optional<Parsed> parse(String event, JsonNode payload) {
        String action = payload.path("action").asText();
        JsonNode pr = payload.path("pull_request");
        Optional<UUID> jobId = jobIdFromBranch(pr.path("head").path("ref").asText(null));
        if (jobId.isEmpty()) {
            return Optional.empty();
        }
        if ("pull_request".equals(event) && "closed".equals(action)) {
            boolean merged = pr.path("merged").asBoolean(false);
            String who = merged ? pr.path("merged_by").path("login").asText(null) : payload.path("sender").path("login").asText(null);
            return Optional.of(new Parsed(jobId.get(), merged ? ReviewDecision.APPROVED : ReviewDecision.ABANDON,
                    null, who == null ? "github" : who, null));
        }
        if ("pull_request_review".equals(event) && "submitted".equals(action)) {
            JsonNode review = payload.path("review");
            if (!"changes_requested".equalsIgnoreCase(review.path("state").asText())) {
                return Optional.empty();
            }
            boolean design = false;
            for (JsonNode label : pr.path("labels")) {
                design |= DESIGN_LABEL.equalsIgnoreCase(label.path("name").asText());
            }
            String who = review.path("user").path("login").asText(null);
            return Optional.of(new Parsed(jobId.get(), ReviewDecision.CHANGES_REQUESTED,
                    design ? ReviewRoute.DESIGN : ReviewRoute.CODE, who == null ? "github" : who,
                    review.path("body").asText(null)));
        }
        return Optional.empty();
    }

    static Optional<UUID> jobIdFromBranch(String ref) {
        if (ref == null || !ref.startsWith(BRANCH_PREFIX)) {
            return Optional.empty();
        }
        try {
            return Optional.of(UUID.fromString(ref.substring(BRANCH_PREFIX.length())));
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
    }

    /** So sánh hằng thời gian chữ ký {@code sha256=<hex>}. Thiếu secret → luôn từ chối. */
    static boolean verify(String secret, byte[] body, String signature) {
        if (secret == null || secret.isBlank() || signature == null || !signature.startsWith("sha256=")) {
            return false;
        }
        return MessageDigest.isEqual(sign(secret, body).getBytes(StandardCharsets.US_ASCII),
                signature.getBytes(StandardCharsets.US_ASCII));
    }

    static String sign(String secret, byte[] body) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return "sha256=" + HexFormat.of().formatHex(mac.doFinal(body));
        } catch (NoSuchAlgorithmException | InvalidKeyException e) {
            throw new IllegalStateException(e);
        }
    }
}
