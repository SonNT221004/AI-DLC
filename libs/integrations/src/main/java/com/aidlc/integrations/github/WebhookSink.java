package com.aidlc.integrations.github;

import com.aidlc.contracts.github.GitHubWebhookSignature;
import com.aidlc.integrations.IntegrationException;
import com.aidlc.integrations.IntegrationException.Kind;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

/** Nơi fake GitHub giao webhook khi giả lập hành động của con người trên PR. */
public interface WebhookSink {

    void deliver(String event, String deliveryId, byte[] payload);

    /** Không gửi đi đâu (fake chỉ ghi lại trong bộ nhớ). */
    WebhookSink NONE = (event, deliveryId, payload) -> {
    };

    /** POST tới backend {@code /api/webhooks/github}, ký HMAC như GitHub thật. */
    static WebhookSink http(String url, String secret) {
        HttpClient client = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(Duration.ofSeconds(5)).build();
        return (event, deliveryId, payload) -> {
            var request = HttpRequest.newBuilder(URI.create(url))
                    .timeout(Duration.ofSeconds(15))
                    .header("Content-Type", "application/json")
                    .header(GitHubWebhookSignature.EVENT_HEADER, event)
                    .header(GitHubWebhookSignature.DELIVERY_HEADER, deliveryId)
                    .header(GitHubWebhookSignature.HEADER, GitHubWebhookSignature.sign(secret, payload))
                    .POST(HttpRequest.BodyPublishers.ofByteArray(payload))
                    .build();
            try {
                HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());
                if (response.statusCode() / 100 != 2) {
                    throw new IntegrationException("github-webhook", Kind.INVALID, response.statusCode(),
                            "webhook " + event + " → HTTP " + response.statusCode() + ": " + response.body(), null);
                }
            } catch (IOException e) {
                throw new IntegrationException("github-webhook", Kind.UNAVAILABLE, 0, "webhook " + event + ": " + e.getMessage(), e);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IntegrationException("github-webhook", Kind.UNAVAILABLE, 0, "interrupted", e);
            }
        };
    }
}
