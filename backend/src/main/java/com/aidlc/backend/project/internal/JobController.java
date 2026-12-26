package com.aidlc.backend.project.internal;

import com.aidlc.backend.platform.security.CurrentUser;
import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

@RestController
@RequestMapping("/api/orgs/{orgId}")
class JobController {

    private final JobService service;
    private final JobEventStream stream;
    private final DocumentDownloads downloads;

    JobController(JobService service, JobEventStream stream, DocumentDownloads downloads) {
        this.service = service;
        this.stream = stream;
        this.downloads = downloads;
    }

    @PostMapping("/projects/{projectId}/jobs")
    @ResponseStatus(HttpStatus.CREATED)
    JobView start(@PathVariable UUID orgId, @PathVariable UUID projectId, @Valid @RequestBody JobRequests.Start req) {
        var user = CurrentUser.requireOrg(orgId, JobService.STARTERS);
        return service.start(orgId, projectId, user, req);
    }

    @GetMapping("/projects/{projectId}/jobs")
    List<JobView> list(@PathVariable UUID orgId, @PathVariable UUID projectId) {
        CurrentUser.requireOrg(orgId);
        return service.list(orgId, projectId);
    }

    @GetMapping("/jobs/{jobId}")
    JobView get(@PathVariable UUID orgId, @PathVariable UUID jobId) {
        CurrentUser.requireOrg(orgId);
        return service.get(orgId, jobId);
    }

    @GetMapping("/jobs/{jobId}/history")
    List<JobHistoryEntry.HistoryView> history(@PathVariable UUID orgId, @PathVariable UUID jobId) {
        CurrentUser.requireOrg(orgId);
        return service.history(orgId, jobId);
    }

    @GetMapping("/jobs/{jobId}/documents")
    List<DocumentVersion.DocumentView> documents(@PathVariable UUID orgId, @PathVariable UUID jobId) {
        CurrentUser.requireOrg(orgId);
        return service.documents(orgId, jobId);
    }

    /** Link tải một phiên bản tài liệu (mặc định mới nhất): pre-signed URL khi object store là S3. */
    @GetMapping("/jobs/{jobId}/documents/link")
    DocumentDownloads.DocumentLink documentLink(@PathVariable UUID orgId, @PathVariable UUID jobId,
            @RequestParam String path, @RequestParam(required = false) Integer version) {
        CurrentUser.requireOrg(orgId);
        return downloads.link(orgId, jobId, path, version);
    }

    /** Nội dung tài liệu qua backend (kho không có pre-signed URL, hoặc client không tải thẳng từ S3). */
    @GetMapping("/jobs/{jobId}/documents/content")
    ResponseEntity<byte[]> documentContent(@PathVariable UUID orgId, @PathVariable UUID jobId,
            @RequestParam String path, @RequestParam(required = false) Integer version) {
        CurrentUser.requireOrg(orgId);
        var c = downloads.content(orgId, jobId, path, version);
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(c.contentType()))
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.inline()
                        .filename(path.substring(path.lastIndexOf('/') + 1), java.nio.charset.StandardCharsets.UTF_8)
                        .build().toString())
                .header("X-Document-Version", Integer.toString(c.version()))
                .body(c.bytes());
    }

    /** Tiến độ realtime: event {@code job} mỗi khi trạng thái đổi hoặc có event nghiệp vụ. */
    @GetMapping(path = "/jobs/{jobId}/events", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    SseEmitter events(@PathVariable UUID orgId, @PathVariable UUID jobId) {
        CurrentUser.requireOrg(orgId);
        return stream.subscribe(service.get(orgId, jobId));
    }

    @PostMapping("/jobs/{jobId}/approve")
    @ResponseStatus(HttpStatus.ACCEPTED)
    void approve(@PathVariable UUID orgId, @PathVariable UUID jobId, @Valid @RequestBody JobRequests.Approve req) {
        var user = CurrentUser.requireOrg(orgId, JobService.REVIEWERS);
        service.approve(orgId, jobId, user, req);
    }

    @PostMapping("/jobs/{jobId}/changes")
    @ResponseStatus(HttpStatus.ACCEPTED)
    void changes(@PathVariable UUID orgId, @PathVariable UUID jobId, @Valid @RequestBody JobRequests.Changes req) {
        var user = CurrentUser.requireOrg(orgId, JobService.REVIEWERS);
        service.requestChanges(orgId, jobId, user, req);
    }

    @PostMapping("/jobs/{jobId}/review")
    @ResponseStatus(HttpStatus.ACCEPTED)
    void review(@PathVariable UUID orgId, @PathVariable UUID jobId, @Valid @RequestBody JobRequests.Review req) {
        var user = CurrentUser.requireOrg(orgId, JobService.REVIEWERS);
        service.review(orgId, jobId, user, req);
    }

    @PostMapping("/jobs/{jobId}/resolve-blocked")
    @ResponseStatus(HttpStatus.ACCEPTED)
    void resolveBlocked(@PathVariable UUID orgId, @PathVariable UUID jobId,
            @Valid @RequestBody JobRequests.ResolveBlocked req) {
        var user = CurrentUser.requireOrg(orgId, JobService.REVIEWERS);
        service.resolveBlocked(orgId, jobId, user, req);
    }

    @PostMapping("/jobs/{jobId}/cancel")
    @ResponseStatus(HttpStatus.ACCEPTED)
    void cancel(@PathVariable UUID orgId, @PathVariable UUID jobId,
            @Valid @RequestBody(required = false) JobRequests.Cancel req) {
        var user = CurrentUser.requireOrg(orgId);
        service.cancel(orgId, jobId, user, req);
    }
}
