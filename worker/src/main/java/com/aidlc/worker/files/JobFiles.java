package com.aidlc.worker.files;

import com.aidlc.contracts.workflow.ArtifactRef;
import com.aidlc.shared.storage.ObjectStore;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Optional;
import org.springframework.stereotype.Component;

/**
 * File của job trong object store. Mỗi phiên bản một object: {@code jobs/<jobId>/v<version>/<path>}.
 *
 * <p>Ghi lại nội dung giống phiên bản trước → giữ phiên bản cũ (không tăng version). Nhờ vậy activity
 * retry và vòng sửa không đổi nội dung không sinh phiên bản mới.
 */
@Component
public class JobFiles {

    private final ObjectStore store;

    public JobFiles(ObjectStore store) {
        this.store = store;
    }

    public static String objectKey(String jobId, int version, String path) {
        return ObjectStore.checkKey("jobs/" + jobId + "/v" + version + "/" + path);
    }

    /**
     * @param previous phiên bản hiện tại của path (null nếu chưa có)
     */
    public ArtifactRef write(String jobId, String stepId, String unitId, String path, String content, ArtifactRef previous) {
        String sha = sha256(content);
        if (previous != null && sha.equals(previous.sha256())) {
            return previous;
        }
        int version = previous == null ? 1 : previous.version() + 1;
        String key = objectKey(jobId, version, path);
        // Cùng key luôn là cùng (job, path, version): ghi lại khi retry là ghi đè chính nó.
        store.put(key, content.getBytes(StandardCharsets.UTF_8), contentType(path));
        return new ArtifactRef(stepId, unitId, path, key, sha, version);
    }

    public Optional<String> read(ArtifactRef ref) {
        return store.get(ref.objectKey()).map(b -> new String(b, StandardCharsets.UTF_8));
    }

    public String require(ArtifactRef ref) {
        return read(ref).orElseThrow(() -> new IllegalStateException("object missing: " + ref.objectKey()));
    }

    static String contentType(String path) {
        if (path.endsWith(".md")) {
            return "text/markdown; charset=utf-8";
        }
        if (path.endsWith(".json")) {
            return "application/json";
        }
        if (path.endsWith(".feature")) {
            return "text/plain; charset=utf-8";
        }
        return "application/octet-stream";
    }

    public static String sha256(String content) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
