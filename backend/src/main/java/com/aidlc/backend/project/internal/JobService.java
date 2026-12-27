package com.aidlc.backend.project.internal;

import com.aidlc.backend.connection.api.ConnectionApi;
import com.aidlc.backend.platform.security.CurrentUser;
import com.aidlc.backend.platform.security.Role;
import com.aidlc.backend.platform.web.ApiException;
import com.aidlc.backend.userorg.api.UserOrgApi;
import com.aidlc.contracts.connection.ConnectionProvider;
import com.aidlc.contracts.workflow.JobInput;
import com.aidlc.contracts.workflow.JobSettings;
import com.aidlc.contracts.workflow.JobStatus;
import com.aidlc.contracts.workflow.ProjectProfile;
import com.aidlc.contracts.workflow.signal.ApproveDocuments;
import com.aidlc.contracts.workflow.signal.CancelRequest;
import com.aidlc.contracts.workflow.signal.DocumentChangeRequest;
import com.aidlc.contracts.workflow.signal.ResolveBlocked;
import com.aidlc.contracts.workflow.signal.ReviewResult;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import jakarta.persistence.PersistenceContext;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Start job, gửi signal, đọc trạng thái. Mọi thao tác đều ghi {@code job_history}. */
@Service
class JobService {

    static final Role[] STARTERS = {Role.MEMBER, Role.ADMIN};
    static final Role[] REVIEWERS = {Role.REVIEWER, Role.ADMIN};

    private final ProjectService projects;
    private final JobRepository jobs;
    private final JobHistoryRepository history;
    private final DocumentVersionRepository documents;
    private final JobRecorder recorder;
    private final JobWorkflowGateway workflows;
    private final UserOrgApi userOrg;
    private final ConnectionApi connections;
    private final Clock clock;

    @PersistenceContext
    private EntityManager em;

    JobService(ProjectService projects, JobRepository jobs, JobHistoryRepository history,
            DocumentVersionRepository documents, JobRecorder recorder, JobWorkflowGateway workflows,
            UserOrgApi userOrg, ConnectionApi connections, Clock clock) {
        this.projects = projects;
        this.jobs = jobs;
        this.history = history;
        this.documents = documents;
        this.recorder = recorder;
        this.workflows = workflows;
        this.userOrg = userOrg;
        this.connections = connections;
        this.clock = clock;
    }

    @Transactional
    JobView start(UUID orgId, UUID projectId, CurrentUser user, JobRequests.Start req) {
        Project project = projects.require(orgId, projectId);
        for (ConnectionProvider p : ConnectionProvider.values()) {
            if (!connections.isConnected(orgId, p)) {
                throw ApiException.conflict("connect " + p.name().toLowerCase() + " before starting a job");
            }
        }
        if (jobs.hasActiveJob(projectId)) {
            throw ApiException.conflict("project already has a running job");
        }
        var quota = userOrg.quota(orgId);
        if (jobs.countActive(orgId) >= quota.maxActiveJobs()) {
            throw ApiException.quotaExceeded("active job limit reached (" + quota.maxActiveJobs() + ")");
        }
        var monthStart = LocalDate.now(clock.withZone(ZoneOffset.UTC)).withDayOfMonth(1).atStartOfDay().toInstant(ZoneOffset.UTC);
        if (jobs.countStartedSince(orgId, monthStart) >= quota.maxJobsPerMonth()) {
            throw ApiException.quotaExceeded("monthly job limit reached (" + quota.maxJobsPerMonth() + ")");
        }

        List<String> inputs = req.inputDocuments() == null ? List.of() : List.copyOf(req.inputDocuments());
        Job job = new Job(projectId, orgId, jobs.maxCycle(projectId) + 1, req.intent(), recorder.json(inputs),
                user.userId(), clock.instant());
        try {
            jobs.saveAndFlush(job);
        } catch (DataIntegrityViolationException e) {
            // Hai request start cùng lúc: index "một job đang chạy mỗi dự án" chặn request thứ hai.
            throw ApiException.conflict("project already has a running job");
        }
        recorder.history(job.id(), "STARTED", user.userId().toString(), "cycle " + job.cycle());

        ProjectSpec spec = project.spec();
        JobInput input = new JobInput(job.id().toString(), projectId.toString(), orgId.toString(), job.cycle(),
                user.userId().toString(), req.intent(), inputs,
                new ProjectProfile(spec.declaredType(), spec.hasUi(), spec.modifyExistingOnly(), spec.hasPublicApi(), null),
                spec.repository(), spec.confluenceSpace(), spec.jiraProjectKey(),
                new JobSettings(null, null, 0, 0, 0, req.stepFlags()));
        // Lỗi start → exception → transaction rollback, không để lại job "ma" trong DB.
        workflows.start(input);
        return recorder.view(job, null);
    }

    @Transactional(readOnly = true)
    List<JobView> list(UUID orgId, UUID projectId) {
        projects.require(orgId, projectId);
        return jobs.findByProject(projectId).stream().map(j -> recorder.view(j, null)).toList();
    }

    /** Trạng thái job; job còn chạy thì query workflow và đồng bộ luôn vào DB. */
    @Transactional
    JobView get(UUID orgId, UUID jobId) {
        Job job = require(orgId, jobId);
        JobStatus live = null;
        if (job.isActive()) {
            live = workflows.queryStatus(jobId.toString()).orElse(null);
            if (live != null) {
                // Khóa dòng job: GET song song và đồng bộ định kỳ không cùng ghi một phiên bản tài liệu.
                em.refresh(job, LockModeType.PESSIMISTIC_WRITE);
                if (job.isActive()) {
                    recorder.apply(job, live);
                    if (live.state().isTerminal()) {
                        // Workflow đã đóng thì ghi kết quả cuối (release tag...) và kết thúc job ngay.
                        workflows.closedResult(jobId.toString()).ifPresent(r -> recorder.apply(job, r));
                    }
                }
            }
        }
        return recorder.view(job, live);
    }

    @Transactional(readOnly = true)
    List<JobHistoryEntry.HistoryView> history(UUID orgId, UUID jobId) {
        require(orgId, jobId);
        return history.findByJob(jobId).stream().map(JobHistoryEntry::view).toList();
    }

    @Transactional(readOnly = true)
    List<DocumentVersion.DocumentView> documents(UUID orgId, UUID jobId) {
        require(orgId, jobId);
        return documents.findByJob(jobId).stream().map(DocumentVersion::view).toList();
    }

    @Transactional
    void approve(UUID orgId, UUID jobId, CurrentUser user, JobRequests.Approve req) {
        Job job = requireActive(orgId, jobId);
        var signal = build(() -> new ApproveDocuments(user.userId().toString(), req.documentRevision(), req.comment()));
        recorder.history(job.id(), "APPROVE_DOCUMENTS", user.userId().toString(),
                "revision " + req.documentRevision() + note(req.comment()));
        workflows.approveDocuments(jobId.toString(), signal);
    }

    @Transactional
    void requestChanges(UUID orgId, UUID jobId, CurrentUser user, JobRequests.Changes req) {
        Job job = requireActive(orgId, jobId);
        var signal = build(() -> new DocumentChangeRequest(user.userId().toString(), req.feedback(),
                req.targetSteps(), req.documentRevision()));
        recorder.history(job.id(), "REQUEST_DOCUMENT_CHANGES", user.userId().toString(), req.feedback());
        workflows.requestDocumentChanges(jobId.toString(), signal);
    }

    @Transactional
    void review(UUID orgId, UUID jobId, CurrentUser user, JobRequests.Review req) {
        Job job = requireActive(orgId, jobId);
        var signal = build(() -> new ReviewResult(req.decision(), req.route(), user.userId().toString(),
                req.comment(), req.unitIds(), "web-app", "web:" + UUID.randomUUID()));
        recorder.history(job.id(), "REVIEW_RESULT", user.userId().toString(),
                req.decision() + (signal.route() == null ? "" : "/" + signal.route()) + note(req.comment()));
        workflows.reviewResult(jobId.toString(), signal);
    }

    /** Từ GitHub webhook; {@code deliveryId} chống xử lý lại khi GitHub giao lại. */
    @Transactional
    boolean reviewFromWebhook(UUID jobId, ReviewResult signal) {
        Job job = jobs.findById(jobId).orElse(null);
        if (job == null || !job.isActive()) {
            return false;
        }
        String detail = signal.decision() + (signal.route() == null ? "" : "/" + signal.route()) + note(signal.comment());
        if (!recorder.historyOnce(job.id(), "REVIEW_RESULT", "github:" + signal.reviewer(), detail,
                "github:" + signal.deliveryId())) {
            return false;
        }
        workflows.reviewResult(jobId.toString(), signal);
        return true;
    }

    @Transactional
    void resolveBlocked(UUID orgId, UUID jobId, CurrentUser user, JobRequests.ResolveBlocked req) {
        Job job = requireActive(orgId, jobId);
        var signal = build(() -> new ResolveBlocked(req.action(), req.route(), req.guidance(), user.userId().toString()));
        recorder.history(job.id(), "RESOLVE_BLOCKED", user.userId().toString(),
                req.action() + (req.route() == null ? "" : "/" + req.route()) + note(req.guidance()));
        workflows.resolveBlocked(jobId.toString(), signal);
    }

    @Transactional
    void cancel(UUID orgId, UUID jobId, CurrentUser user, JobRequests.Cancel req) {
        Job job = requireActive(orgId, jobId);
        if (!user.isAdmin() && !job.requestedBy().equals(user.userId())) {
            throw ApiException.forbidden("only the requester or an admin can cancel this job");
        }
        String reason = req == null ? null : req.reason();
        recorder.history(job.id(), "CANCEL", user.userId().toString(), reason);
        workflows.cancel(jobId.toString(), new CancelRequest(user.userId().toString(), reason));
    }

    Job require(UUID orgId, UUID jobId) {
        return jobs.findInOrg(orgId, jobId).orElseThrow(() -> ApiException.notFound("job not found"));
    }

    private Job requireActive(UUID orgId, UUID jobId) {
        Job job = require(orgId, jobId);
        if (!job.isActive()) {
            throw ApiException.conflict("job already ended (" + job.state() + ")");
        }
        return job;
    }

    /** Lỗi kiểm tra trong record của contracts → 400. */
    private static <T> T build(Supplier<T> factory) {
        try {
            return factory.get();
        } catch (IllegalArgumentException e) {
            throw ApiException.badRequest(e.getMessage());
        }
    }

    private static String note(String comment) {
        return comment == null || comment.isBlank() ? "" : ": " + comment;
    }
}
