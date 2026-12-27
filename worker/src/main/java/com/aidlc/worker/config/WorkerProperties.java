package com.aidlc.worker.config;

import java.time.Duration;
import java.nio.file.Path;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * {@code aidlc.worker.*}.
 *
 * @param enabled          đăng ký và chạy Temporal worker (tắt trong test context)
 * @param skillsDirectory  thư mục skills ngoài jar; rỗng = classpath {@code skills/}
 * @param workDirectory    thư mục tạm để checkout repo (0.2, Construction)
 * @param stubUnitCount    số unit {@code StubAgentRunner} sinh ở 2.7
 * @param stubFailurePlan  JSON lỗi cố ý {@code StubAgentRunner} đưa vào báo cáo 3.6 (xem {@code FailureInjection}); rỗng = không
 * @param temporal         kết nối Temporal
 * @param stubStepDelay    StubAgentRunner chờ thêm mỗi bước agent (giả lập agent chạy lâu, để thử kill worker); rỗng = 0
 */
@ConfigurationProperties("aidlc.worker")
public record WorkerProperties(boolean enabled, String skillsDirectory, Path workDirectory, int stubUnitCount,
        String stubFailurePlan,
        Temporal temporal, Duration stubStepDelay) {

    public WorkerProperties {
        workDirectory = workDirectory == null ? Path.of(System.getProperty("java.io.tmpdir"), "aidlc-work") : workDirectory;
        stubUnitCount = stubUnitCount <= 0 ? 2 : stubUnitCount;
        temporal = temporal == null ? new Temporal(null, null) : temporal;
        stubStepDelay = stubStepDelay == null || stubStepDelay.isNegative() ? Duration.ZERO : stubStepDelay;
    }

    public record Temporal(String address, String namespace) {
        public Temporal {
            address = address == null || address.isBlank() ? "localhost:7233" : address;
            namespace = namespace == null || namespace.isBlank() ? "default" : namespace;
        }
    }
}
