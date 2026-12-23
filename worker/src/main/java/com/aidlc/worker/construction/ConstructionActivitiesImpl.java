package com.aidlc.worker.construction;

import com.aidlc.contracts.report.CoverageReport;
import com.aidlc.contracts.report.DefectTriage;
import com.aidlc.contracts.report.GateResult;
import com.aidlc.contracts.report.QaReport;
import com.aidlc.contracts.report.QaThresholds;
import com.aidlc.contracts.report.SecurityReport;
import com.aidlc.contracts.report.VersionLock;
import com.aidlc.contracts.workflow.ArtifactRef;
import com.aidlc.contracts.workflow.JobInput;
import com.aidlc.contracts.workflow.RepositoryRef;
import com.aidlc.integrations.IntegrationClients;
import com.aidlc.integrations.IntegrationException;
import com.aidlc.integrations.github.GitHubClient;
import com.aidlc.integrations.github.GitWorkspace;
import com.aidlc.integrations.github.PullRequest;
import com.aidlc.integrations.github.PullRequestUpsert;
import com.aidlc.integrations.jira.JiraClient;
import com.aidlc.worker.activity.Failures;
import com.aidlc.worker.activity.PublishedPages;
import com.aidlc.worker.config.WorkerProperties;
import com.aidlc.worker.files.JobFiles;
import com.aidlc.worker.files.TempDirs;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import io.temporal.failure.ApplicationFailure;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

@Component
public class ConstructionActivitiesImpl implements ConstructionActivities {

    private static final Logger log = LoggerFactory.getLogger(ConstructionActivitiesImpl.class);

    public static final String BUILD_AND_TEST = "aidlc-docs/construction/build-and-test/";
    public static final String TRIAGE_FILE = BUILD_AND_TEST + "defect-triage.json";
    public static final String SIGNOFF_FILE = BUILD_AND_TEST + "human-signoff.md";
    public static final String PR_LABEL = "aidlc";
    static final int PUSH_ATTEMPTS = 5;

    private static final ObjectMapper JSON = new ObjectMapper()
            .enable(SerializationFeature.INDENT_OUTPUT)
            .enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS)
            .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);

    private final WorkerProperties props;
    private final JobFiles files;
    private final IntegrationClients integrations;

    public ConstructionActivitiesImpl(WorkerProperties props, JobFiles files, IntegrationClients integrations) {
        this.props = props;
        this.files = files;
        this.integrations = integrations;
    }

    public static String tagName(String jobId) {
        return "aidlc-approved-" + jobId;
    }

    // ------------------------------------------------------------------ LOCK

    @Override
    public LockResult lockUnitVersion(LockInput in) {
        Map<String, String> contents = new TreeMap<>();
        Map<String, String> hashes = new TreeMap<>();
        for (ArtifactRef ref : in.files()) {
            contents.put(ref.path(), files.require(ref));
            hashes.put(ref.path(), ref.sha256());
        }
        VersionLocker.Check check = VersionLocker.check(in.unitId(), contents, in.job().profile().hasUi());
        if (!check.passed()) {
            return new LockResult(false, check.problems(), null, 0, List.of());
        }
        VersionLock previous = null;
        if (in.previousLock() != null) {
            try {
                previous = JSON.readValue(files.require(in.previousLock()), VersionLock.class);
            } catch (IOException e) {
                log.warn("cannot read previous lock {}: {}", in.previousLock().objectKey(), e.getMessage());
            }
        }
        if (previous != null && previous.files().equals(hashes)) {
            // Cùng nội dung → giữ nguyên bản khóa (retry, chạy lại không đổi thiết kế).
            return new LockResult(true, List.of(), in.previousLock(), previous.version(), List.of());
        }
        int version = previous == null ? 1 : previous.version() + 1;
        VersionLock lock = new VersionLock(in.unitId(), version, hashes, check.baselinePassed(), in.lockedAt());
        String path = VersionLocker.lockPath(in.unitId());
        ArtifactRef ref = files.write(in.job().jobId(), "LOCK", in.unitId(), path, json(lock), in.previousLock());
        List<String> stale = version > 1 ? in.staleCandidates().stream().map(ArtifactRef::path).sorted().toList() : List.of();
        return new LockResult(true, List.of(), ref, version, stale);
    }

    // ------------------------------------------------------------------ commit

    @Override
    public CommitResult commitUnit(CommitInput in) {
        JobInput job = in.job();
        RepositoryRef repo = requireRepo(job);
        String branch = RepositoryRef.jobBranch(job.jobId());
        try {
            GitHubClient github = integrations.github(job.orgId());
            IntegrationException last = null;
            for (int attempt = 1; attempt <= PUSH_ATTEMPTS; attempt++) {
                Path dir = TempDirs.create(props.workDirectory(), "commit-");
                try (GitWorkspace ws = GitWorkspace.checkout(github.remote(repo), branch, repo.baseBranch(), dir)) {
                    for (ArtifactRef ref : in.files()) {
                        Path target = ws.dir().resolve(ref.path()).normalize();
                        if (!target.startsWith(ws.dir()) || ref.path().startsWith(".git/") || ref.path().equals(".git")) {
                            throw Failures.config("refusing to write outside the repository: " + ref.path());
                        }
                        Files.createDirectories(target.getParent());
                        Files.writeString(target, files.require(ref), StandardCharsets.UTF_8);
                    }
                    var sha = ws.commitAll(in.message(), GitWorkspace.BOT);
                    ws.push();
                    String head = sha.or(ws::head).orElseThrow(() -> Failures.config("nothing to commit on an empty repository"));
                    return new CommitResult(head, sha.isPresent());
                } catch (IntegrationException e) {
                    if (e.kind() != IntegrationException.Kind.CONFLICT) {
                        throw e;
                    }
                    // Unit khác vừa push lên cùng branch: clone lại và ghi lại file lên đầu mới.
                    last = e;
                    log.info("push of unit {} conflicted (attempt {}), retrying", in.unitId(), attempt);
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                } finally {
                    TempDirs.deleteRecursively(dir);
                }
            }
            throw last;
        } catch (IntegrationException e) {
            throw Failures.from(e);
        }
    }

    @Override
    public String branchHead(JobInput job) {
        RepositoryRef repo = requireRepo(job);
        try {
            return integrations.github(job.orgId()).branchHead(repo, RepositoryRef.jobBranch(job.jobId()))
                    .orElseThrow(() -> ApplicationFailure.newNonRetryableFailure(
                            "branch " + RepositoryRef.jobBranch(job.jobId()) + " has no commit", Failures.CONFIG));
        } catch (IntegrationException e) {
            throw Failures.from(e);
        }
    }

    // ------------------------------------------------------------------ Cổng G / FIX

    @Override
    public GateResult evaluateQualityGate(GateInput in) {
        QaReport qa;
        CoverageReport coverage;
        SecurityReport security;
        try {
            qa = read(in.qaReport(), QaReport.class);
        } catch (RuntimeException | IOException e) {
            return QualityGate.unreadable(in.headSha(), QualityGate.QA_REPORT, message(e));
        }
        try {
            coverage = read(in.coverageReport(), CoverageReport.class);
        } catch (RuntimeException | IOException e) {
            return QualityGate.unreadable(in.headSha(), QualityGate.COVERAGE_REPORT, message(e));
        }
        try {
            security = read(in.securityReport(), SecurityReport.class);
        } catch (RuntimeException | IOException e) {
            return QualityGate.unreadable(in.headSha(), QualityGate.SECURITY_REPORT, message(e));
        }
        return QualityGate.evaluate(in.headSha(), qa, coverage, security,
                thresholds(in.thresholds(), in.job().profile().hasUi()));
    }

    /** Ngưỡng chặt nhất trong các unit; không unit nào chạy 3.2 → mặc định. */
    QaThresholds thresholds(List<ArtifactRef> refs, boolean hasUi) {
        QaThresholds result = null;
        for (ArtifactRef ref : refs) {
            QaThresholds t;
            try {
                t = read(ref, QaThresholds.class);
            } catch (IOException | RuntimeException e) {
                log.warn("ignoring unreadable thresholds {}: {}", ref.path(), message(e));
                continue;
            }
            result = result == null ? t : merge(result, t);
        }
        QaThresholds t = result == null ? QaThresholds.defaults() : result;
        if (hasUi || !t.requiredSuites().contains("unit-fe")) {
            return t;
        }
        // Không có UI thì không có unit test frontend.
        List<String> suites = t.requiredSuites().stream().filter(s -> !s.equals("unit-fe")).toList();
        return new QaThresholds(t.minLineCoverage(), t.minBranchCoverage(), suites, t.requiredSecurityTools());
    }

    private static QaThresholds merge(QaThresholds a, QaThresholds b) {
        List<String> suites = new ArrayList<>(a.requiredSuites());
        b.requiredSuites().stream().filter(s -> !suites.contains(s)).forEach(suites::add);
        List<String> tools = new ArrayList<>(a.requiredSecurityTools());
        b.requiredSecurityTools().stream().filter(s -> !tools.contains(s)).forEach(tools::add);
        return new QaThresholds(Math.max(a.minLineCoverage(), b.minLineCoverage()),
                Math.max(a.minBranchCoverage(), b.minBranchCoverage()), suites, tools);
    }

    @Override
    public TriageOutcome triageDefects(TriageInput in) {
        DefectTriager.Result r = DefectTriager.triage(in.round(), in.commitSha(), in.defects(), in.attempts(), in.maxAttempts());
        ArtifactRef ref = files.write(in.job().jobId(), "FIX", null, TRIAGE_FILE, triageJson(r.triage()), in.previous());
        return new TriageOutcome(r.triage(), r.attempts(), ref);
    }

    /** Tuyến sửa ghi theo thứ tự cố định (Set trong record không có thứ tự ổn định). */
    private static String triageJson(DefectTriage t) {
        Map<String, Object> doc = new LinkedHashMap<>();
        doc.put("round", t.round());
        doc.put("commitSha", t.commitSha());
        doc.put("blocked", t.blocked());
        doc.put("blockedDefects", t.blockedDefects());
        List<Map<String, Object>> entries = new ArrayList<>();
        for (var e : t.entries()) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("defect", e.defect());
            m.put("routes", e.routes().stream().map(Enum::name).sorted().toList());
            m.put("attempt", e.attempt());
            entries.add(m);
        }
        doc.put("entries", entries);
        return json(doc);
    }

    // ------------------------------------------------------------------ PR / duyệt

    @Override
    public PullRequestInfo openPullRequest(PullRequestInput in) {
        JobInput job = in.job();
        RepositoryRef repo = requireRepo(job);
        StringBuilder body = new StringBuilder();
        body.append("Pull Request do AIDLC tạo cho job `").append(job.jobId()).append("` (cycle ").append(job.cycle()).append(").\n\n");
        body.append("## Ý định\n\n").append(job.intent()).append("\n\n");
        body.append("## Kiểm tra chất lượng\n\n");
        body.append("- Cổng G: **đạt** trên commit `").append(in.headSha()).append("`\n");
        body.append("- Số vòng FIX: ").append(in.fixRounds()).append("\n");
        body.append("- Unit: ").append(String.join(", ", in.unitIds())).append("\n\n");
        body.append("## Tài liệu\n\n");
        String index = in.links().confluencePages().get(PublishedPages.INDEX);
        if (index != null) {
            body.append("- Confluence: ").append(index).append("\n");
        }
        for (ArtifactRef r : in.reports()) {
            String url = in.links().confluencePages().get(r.path());
            body.append("- ").append(r.path().substring(r.path().lastIndexOf('/') + 1))
                    .append(url == null ? "" : ": " + url).append("\n");
        }
        if (in.links().jiraEpic() != null) {
            body.append("- Jira epic: ").append(in.links().jiraEpic()).append("\n");
        }
        body.append("\n## Review\n\n")
                .append("- Merge: chấp nhận, job hoàn tất.\n")
                .append("- Request changes: AIDLC sửa code (3.5a); thêm label `aidlc:design-change` để sửa thiết kế/AC (3.1).\n")
                .append("- Đóng PR không merge: bỏ cycle này.\n");
        String title = "AIDLC: " + firstLine(job.intent());
        try {
            PullRequest pr = integrations.github(job.orgId()).upsertPullRequest(new PullRequestUpsert(repo,
                    RepositoryRef.jobBranch(job.jobId()), null, title, body.toString(), List.of(PR_LABEL)));
            return new PullRequestInfo(pr.number(), pr.url(), pr.headSha(), pr.created());
        } catch (IntegrationException e) {
            throw Failures.from(e);
        }
    }

    @Override
    public SignoffResult signOff(SignoffInput in) {
        JobInput job = in.job();
        RepositoryRef repo = requireRepo(job);
        String tag = tagName(job.jobId());
        StringBuilder md = new StringBuilder("# Human sign-off\n\n");
        md.append("| Mục | Giá trị |\n| --- | --- |\n");
        md.append("| Job | `").append(job.jobId()).append("` (cycle ").append(job.cycle()).append(") |\n");
        md.append("| Người duyệt | ").append(in.review().reviewer()).append(" |\n");
        md.append("| Nguồn | ").append(in.review().source()).append(" |\n");
        md.append("| Pull Request | ").append(in.pullRequest() == null ? "(không có)" : in.pullRequest().url()).append(" |\n");
        md.append("| Commit đã duyệt | `").append(in.headSha()).append("` |\n");
        md.append("| Tag | `").append(tag).append("` |\n");
        md.append("| Thời điểm | ").append(in.signedAt()).append(" |\n\n");
        if (in.review().comment() != null && !in.review().comment().isBlank()) {
            md.append("## Nhận xét\n\n").append(in.review().comment()).append("\n");
        }
        try {
            integrations.github(job.orgId()).createTag(repo, tag, in.headSha());
        } catch (IntegrationException e) {
            throw Failures.from(e);
        }
        ArtifactRef ref = files.write(job.jobId(), "SIGNOFF", null, SIGNOFF_FILE, md.toString(), in.previous());
        List<String> issues = new ArrayList<>(in.links().jiraTasks().values().stream().sorted().toList());
        if (in.links().jiraEpic() != null) {
            issues.add(in.links().jiraEpic());
        }
        transitionIssues(new JiraTransitionInput(job, issues, "Done"));
        return new SignoffResult(ref, tag);
    }

    @Override
    public void transitionIssues(JiraTransitionInput in) {
        if (in.issueKeys().isEmpty()) {
            return;
        }
        JiraClient jira;
        try {
            jira = integrations.jira(in.job().orgId());
        } catch (IntegrationException e) {
            throw Failures.from(e);
        }
        for (String key : in.issueKeys()) {
            try {
                jira.transition(key, in.status());
            } catch (IntegrationException e) {
                if (e.retryable()) {
                    throw Failures.from(e);
                }
                log.warn("Jira {} → '{}' skipped: {}", key, in.status(), e.getMessage());
            }
        }
    }

    // ------------------------------------------------------------------ tiện ích

    private static RepositoryRef requireRepo(JobInput job) {
        if (job.repository() == null) {
            throw Failures.config("project has no GitHub repository");
        }
        return job.repository();
    }

    private <T> T read(ArtifactRef ref, Class<T> type) throws IOException {
        if (ref == null) {
            throw new IllegalStateException("report was not produced");
        }
        return JSON.readValue(files.require(ref), type);
    }

    private static String message(Throwable e) {
        Throwable t = e;
        while (t.getCause() != null) {
            t = t.getCause();
        }
        return t.getMessage() == null ? t.getClass().getSimpleName() : t.getMessage();
    }

    private static String json(Object o) {
        try {
            return JSON.writeValueAsString(o) + "\n";
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String firstLine(String s) {
        String line = s.strip().lines().findFirst().orElse(s);
        return line.length() > 200 ? line.substring(0, 200) + "…" : line;
    }
}
