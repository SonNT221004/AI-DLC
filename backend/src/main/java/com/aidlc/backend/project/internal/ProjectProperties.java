package com.aidlc.backend.project.internal;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * {@code aidlc.*} của module Project.
 *
 * @param temporal kết nối Temporal
 * @param github   GitHub webhook
 * @param jobs     đồng bộ trạng thái job từ Temporal
 */
@ConfigurationProperties("aidlc")
record ProjectProperties(Temporal temporal, GitHub github, Jobs jobs) {

    ProjectProperties {
        temporal = temporal == null ? new Temporal(null, null, null) : temporal;
        github = github == null ? new GitHub(null) : github;
        jobs = jobs == null ? new Jobs(true, null, null, null, null, null, null) : jobs;
    }

    /**
     * @param address      host:port của Temporal frontend
     * @param namespace    namespace
     * @param queryTimeout thời gian tối đa cho query/describe (API không bị treo khi worker chậm)
     */
    record Temporal(String address, String namespace, Duration queryTimeout) {
        Temporal {
            address = address == null || address.isBlank() ? "localhost:7233" : address;
            namespace = namespace == null || namespace.isBlank() ? "default" : namespace;
            queryTimeout = queryTimeout == null ? Duration.ofSeconds(5) : queryTimeout;
        }
    }

    /** @param webhookSecret secret dùng ký {@code X-Hub-Signature-256}; rỗng = từ chối mọi webhook */
    record GitHub(String webhookSecret) {
    }

    /**
     * @param syncEnabled   bật job đồng bộ định kỳ
     * @param syncInterval  chu kỳ đồng bộ
     * @param sseTimeout    thời gian giữ một kết nối SSE
     * @param documentLinkTtl hạn của link tải tài liệu (pre-signed URL)
     * @param ssePollInterval khi job có người xem qua SSE: chu kỳ query trạng thái live từ Temporal
     * @param sseHeartbeat  chu kỳ gửi comment giữ kết nối SSE (proxy không cắt kết nối im lặng)
     * @param sseFanout     {@code local} (một instance) hoặc {@code redis} (pub/sub giữa các instance backend)
     */
    record Jobs(Boolean syncEnabled, Duration syncInterval, Duration sseTimeout, Duration documentLinkTtl,
            Duration ssePollInterval, Duration sseHeartbeat, String sseFanout) {
        Jobs {
            syncEnabled = syncEnabled == null || syncEnabled;
            syncInterval = syncInterval == null ? Duration.ofSeconds(10) : syncInterval;
            sseTimeout = sseTimeout == null ? Duration.ofMinutes(30) : sseTimeout;
            documentLinkTtl = documentLinkTtl == null ? Duration.ofMinutes(5) : documentLinkTtl;
            ssePollInterval = ssePollInterval == null ? Duration.ofSeconds(2) : ssePollInterval;
            sseHeartbeat = sseHeartbeat == null ? Duration.ofSeconds(15) : sseHeartbeat;
            sseFanout = sseFanout == null || sseFanout.isBlank() ? "local" : sseFanout.trim().toLowerCase(java.util.Locale.ROOT);
        }
    }
}
