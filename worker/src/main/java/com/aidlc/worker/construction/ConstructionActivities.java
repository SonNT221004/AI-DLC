package com.aidlc.worker.construction;

import com.aidlc.contracts.report.Defect;
import com.aidlc.contracts.report.DefectTriage;
import com.aidlc.contracts.report.GateResult;
import com.aidlc.contracts.workflow.ArtifactRef;
import com.aidlc.contracts.workflow.JobInput;
import com.aidlc.contracts.workflow.JobLinks;
import com.aidlc.contracts.workflow.signal.ReviewResult;
import io.temporal.activity.ActivityInterface;
import java.util.List;
import java.util.Map;

/**
 * Bước CODE của Construction (lớp orchestrator trong tài liệu BDD, làm bằng code, không dùng LLM):
 * khóa phiên bản, commit unit, Cổng G, phân loại lỗi, Pull Request, ghi nhận duyệt, Jira.
 */
@ActivityInterface
public interface ConstructionActivities {

    /** LOCK: đối chiếu chéo output 3.1–3.3, ghi {@code version-lock.json}. */
    LockResult lockUnitVersion(LockInput in);

    /** Ghi file của unit lên branch {@code aidlc/<jobId>}, commit, push. Idempotent. */
    CommitResult commitUnit(CommitInput in);

    /** sha đầu branch job (commit 3.6 sẽ build và kiểm tra). */
    String branchHead(JobInput job);

    /** Cổng G trên 3 báo cáo của 3.6. */
    GateResult evaluateQualityGate(GateInput in);

    /** FIX: phân loại lỗi, đếm lượt theo khóa lỗi, ghi {@code defect-triage.json}. */
    TriageOutcome triageDefects(TriageInput in);

    /** Mở hoặc cập nhật PR duy nhất của job. */
    PullRequestInfo openPullRequest(PullRequestInput in);

    /** PR được duyệt: ghi {@code human-signoff.md}, gắn tag trên commit đã duyệt, Jira → Done. */
    SignoffResult signOff(SignoffInput in);

    /** Chuyển trạng thái issue Jira. Best-effort: trạng thái không có trên Jira thì ghi log và bỏ qua. */
    void transitionIssues(JiraTransitionInput in);

    // ------------------------------------------------------------------ DTO

    /**
     * @param files          output 3.1–3.3 hiện tại của unit
     * @param previousLock   {@code version-lock.json} hiện tại hoặc null
     * @param staleCandidates output 3.5a/3.5b/3.6 sẽ bị coi là cũ nếu khóa lên bản mới
     * @param lockedAt       thời gian workflow (ISO-8601)
     */
    record LockInput(JobInput job, String unitId, List<ArtifactRef> files, ArtifactRef previousLock,
            List<ArtifactRef> staleCandidates, String lockedAt) {
    }

    /**
     * @param accepted  đối chiếu đạt và đã khóa
     * @param problems  lỗi đối chiếu (rỗng khi đạt)
     * @param lock      ref {@code version-lock.json} (null khi không đạt)
     * @param version   phiên bản khóa (0 khi không đạt)
     * @param stale     đường dẫn kết quả cũ bị hủy do khóa lên bản mới
     */
    record LockResult(boolean accepted, List<VersionLocker.Problem> problems, ArtifactRef lock, int version,
            List<String> stale) {
    }

    record CommitInput(JobInput job, String unitId, List<ArtifactRef> files, String message) {
    }

    /** @param changed có commit mới (false = nội dung giống đầu branch) */
    record CommitResult(String sha, boolean changed) {
    }

    record GateInput(JobInput job, String headSha, ArtifactRef qaReport, ArtifactRef coverageReport,
            ArtifactRef securityReport, List<ArtifactRef> thresholds) {
    }

    /**
     * @param attempts  số lượt sửa đã dùng theo khóa lỗi (trước vòng này)
     * @param previous  {@code defect-triage.json} hiện tại hoặc null
     */
    record TriageInput(JobInput job, int round, String commitSha, List<Defect> defects, Map<String, Integer> attempts,
            int maxAttempts, ArtifactRef previous) {
    }

    record TriageOutcome(DefectTriage triage, Map<String, Integer> attempts, ArtifactRef ref) {
    }

    /**
     * @param reports  file build-and-test (link trong mô tả PR)
     */
    record PullRequestInput(JobInput job, String headSha, int fixRounds, JobLinks links, List<String> unitIds,
            List<ArtifactRef> reports) {
    }

    record PullRequestInfo(int number, String url, String headSha, boolean created) {
    }

    record SignoffInput(JobInput job, ReviewResult review, String headSha, PullRequestInfo pullRequest, JobLinks links,
            ArtifactRef previous, String signedAt) {
    }

    record SignoffResult(ArtifactRef signoff, String tag) {
    }

    record JiraTransitionInput(JobInput job, List<String> issueKeys, String status) {
    }
}
