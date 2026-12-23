package com.aidlc.contracts.github;

import java.nio.charset.StandardCharsets;
import java.security.InvalidKeyException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * Chữ ký webhook GitHub ({@code X-Hub-Signature-256: sha256=<hex HMAC-SHA256>}). Dùng chung giữa
 * backend (verify) và fake GitHub (ký khi giả lập webhook).
 */
public final class GitHubWebhookSignature {

    public static final String HEADER = "X-Hub-Signature-256";
    public static final String EVENT_HEADER = "X-GitHub-Event";
    public static final String DELIVERY_HEADER = "X-GitHub-Delivery";
    /** Label trên PR: review changes_requested được route về thiết kế (3.1) thay vì code (3.5a). */
    public static final String DESIGN_LABEL = "aidlc:design-change";

    private GitHubWebhookSignature() {
    }

    public static String sign(String secret, byte[] body) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return "sha256=" + HexFormat.of().formatHex(mac.doFinal(body));
        } catch (NoSuchAlgorithmException | InvalidKeyException e) {
            throw new IllegalStateException(e);
        }
    }

    /** So sánh hằng thời gian. Thiếu secret hoặc chữ ký → luôn false. */
    public static boolean verify(String secret, byte[] body, String signature) {
        if (secret == null || secret.isBlank() || signature == null || !signature.startsWith("sha256=")) {
            return false;
        }
        return MessageDigest.isEqual(sign(secret, body).getBytes(StandardCharsets.US_ASCII),
                signature.getBytes(StandardCharsets.US_ASCII));
    }
}
