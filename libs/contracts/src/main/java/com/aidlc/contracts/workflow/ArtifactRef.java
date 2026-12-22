package com.aidlc.contracts.workflow;

import static com.aidlc.contracts.support.Checks.notBlank;

/**
 * Tham chiếu tới một file đầu ra (không mang nội dung): workflow truyền artifact theo tham chiếu,
 * nội dung nằm ở object storage.
 *
 * @param stepId    bước sinh ra file
 * @param unitId    unit (Construction, per-unit) hoặc null
 * @param path      đường dẫn logic trong workspace, ví dụ {@code inception/requirements.md}
 * @param objectKey key trong object storage
 * @param sha256    hash nội dung, dùng cho version-lock và idempotency khi đẩy Confluence
 * @param version   số lần file được sinh lại (1 = lần đầu)
 */
public record ArtifactRef(
        String stepId,
        String unitId,
        String path,
        String objectKey,
        String sha256,
        int version) {

    public ArtifactRef {
        notBlank(stepId, "stepId");
        notBlank(path, "path");
        notBlank(objectKey, "objectKey");
        if (version < 1) {
            throw new IllegalArgumentException("version must be >= 1");
        }
    }
}
