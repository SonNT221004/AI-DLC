package com.aidlc.backend.project.internal;

import com.aidlc.backend.platform.web.ApiException;
import com.aidlc.shared.storage.ObjectStore;
import java.net.URI;
import java.time.Clock;
import java.time.Instant;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.util.UriComponentsBuilder;

/**
 * Tải tài liệu của job. Client chỉ gửi đường dẫn + phiên bản; object key lấy từ DB sau khi kiểm tra job thuộc org,
 * nên không đọc được object của job khác.
 *
 * <ul>
 *   <li>Object store S3: trả pre-signed URL (hết hạn sau {@code aidlc.jobs.document-link-ttl}), trình duyệt tải thẳng
 *       từ S3, không qua gateway/backend.</li>
 *   <li>Kho khác (file, bộ nhớ): trả URL nội dung của backend ({@code .../documents/content}), cần token như mọi API.</li>
 * </ul>
 */
@Service
class DocumentDownloads {

    /**
     * @param direct    true = pre-signed URL tải không cần token; false = URL của backend, gửi kèm Bearer token
     * @param expiresAt hạn của pre-signed URL; null khi {@code direct = false}
     */
    record DocumentLink(String path, int version, String url, boolean direct, Instant expiresAt) {
    }

    record Content(String path, int version, byte[] bytes, String contentType) {
    }

    private final JobService jobs;
    private final DocumentVersionRepository documents;
    private final ObjectStore store;
    private final ProjectProperties props;
    private final Clock clock;

    DocumentDownloads(JobService jobs, DocumentVersionRepository documents, ObjectStore store, ProjectProperties props,
            Clock clock) {
        this.jobs = jobs;
        this.documents = documents;
        this.store = store;
        this.props = props;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    DocumentLink link(UUID orgId, UUID jobId, String path, Integer version) {
        DocumentVersion doc = find(orgId, jobId, path, version);
        var ttl = props.jobs().documentLinkTtl();
        String name = downloadName(doc);
        return store.presignGet(doc.objectKey(), ttl, name)
                .map(url -> new DocumentLink(doc.path(), doc.version(), url.toString(), true, clock.instant().plus(ttl)))
                .orElseGet(() -> new DocumentLink(doc.path(), doc.version(), contentUrl(orgId, jobId, doc), false, null));
    }

    @Transactional(readOnly = true)
    Content content(UUID orgId, UUID jobId, String path, Integer version) {
        DocumentVersion doc = find(orgId, jobId, path, version);
        byte[] bytes = store.get(doc.objectKey())
                .orElseThrow(() -> ApiException.notFound("document content is missing from storage"));
        return new Content(doc.path(), doc.version(), bytes, contentType(doc.path()));
    }

    private DocumentVersion find(UUID orgId, UUID jobId, String path, Integer version) {
        jobs.require(orgId, jobId);
        if (path == null || path.isBlank()) {
            throw ApiException.badRequest("path is required");
        }
        return documents.findVersions(jobId, path).stream()
                .filter(d -> version == null || d.version() == version)
                .findFirst()
                .orElseThrow(() -> ApiException.notFound("document not found"));
    }

    private static String contentUrl(UUID orgId, UUID jobId, DocumentVersion doc) {
        URI uri = UriComponentsBuilder.fromPath("/api/orgs/{org}/jobs/{job}/documents/content")
                .queryParam("path", doc.path())
                .queryParam("version", doc.version())
                .encode()
                .buildAndExpand(orgId, jobId)
                .toUri();
        return uri.toString();
    }

    /** {@code requirements.md} v2 → {@code requirements-v2.md}. */
    static String downloadName(DocumentVersion doc) {
        String file = doc.path().substring(doc.path().lastIndexOf('/') + 1);
        int dot = file.lastIndexOf('.');
        return dot > 0 ? file.substring(0, dot) + "-v" + doc.version() + file.substring(dot)
                : file + "-v" + doc.version();
    }

    static String contentType(String path) {
        String p = path.toLowerCase();
        if (p.endsWith(".md")) {
            return "text/markdown; charset=UTF-8";
        }
        if (p.endsWith(".json")) {
            return "application/json";
        }
        if (p.endsWith(".yaml") || p.endsWith(".yml")) {
            return "application/yaml";
        }
        if (p.endsWith(".feature") || p.endsWith(".txt") || p.endsWith(".ts") || p.endsWith(".tsx")
                || p.endsWith(".java") || p.endsWith(".py") || p.endsWith(".kt")) {
            return "text/plain; charset=UTF-8";
        }
        return "application/octet-stream";
    }
}
