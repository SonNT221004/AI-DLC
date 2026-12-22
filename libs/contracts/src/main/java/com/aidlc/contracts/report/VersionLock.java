package com.aidlc.contracts.report;

import static com.aidlc.contracts.support.Checks.notBlank;
import static com.aidlc.contracts.support.Checks.orEmpty;

import java.util.List;
import java.util.Map;

/**
 * {@code <unit-id>/version-lock.json}: phiên bản Contract / AC / Scenario / NFR đã khóa của một unit.
 * 3.5a và 3.5b chạy trên cùng một bản khóa.
 *
 * @param unitId         unit
 * @param version        1, 2, ... (lên bản mới khi quay về 3.1)
 * @param files          đường dẫn → sha256 của mọi file 3.1–3.3 được khóa
 * @param baselinePassed các scenario đã pass sẵn trên bản gốc (QA dùng để bỏ qua code thừa)
 * @param lockedAt       thời điểm khóa (ISO-8601, lấy từ thời gian workflow)
 */
public record VersionLock(
        String unitId,
        int version,
        Map<String, String> files,
        List<String> baselinePassed,
        String lockedAt) {

    public VersionLock {
        notBlank(unitId, "unitId");
        notBlank(lockedAt, "lockedAt");
        if (version < 1) {
            throw new IllegalArgumentException("version must be >= 1");
        }
        files = orEmpty(files);
        if (files.isEmpty()) {
            throw new IllegalArgumentException("files must not be empty");
        }
        baselinePassed = orEmpty(baselinePassed);
    }
}
