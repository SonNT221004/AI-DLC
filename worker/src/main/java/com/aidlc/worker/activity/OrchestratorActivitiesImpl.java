package com.aidlc.worker.activity;

import com.aidlc.contracts.stagegraph.StageGraph;
import com.aidlc.contracts.stagegraph.StageGraphs;
import com.aidlc.contracts.stagegraph.StageStep;
import com.aidlc.contracts.workflow.ArtifactRef;
import com.aidlc.contracts.workflow.JobInput;
import com.aidlc.contracts.workflow.JobState;
import com.aidlc.contracts.workflow.ProjectType;
import com.aidlc.contracts.workflow.RepositoryRef;
import com.aidlc.integrations.IntegrationClients;
import com.aidlc.integrations.IntegrationException;
import com.aidlc.integrations.confluence.ConfluencePage;
import com.aidlc.integrations.github.GitHubClient;
import com.aidlc.integrations.github.GitWorkspace;
import com.aidlc.worker.config.WorkerProperties;
import com.aidlc.worker.files.JobFiles;
import com.aidlc.worker.files.TempDirs;
import com.aidlc.worker.stagegraph.ConditionEvaluator;
import com.aidlc.worker.stagegraph.Facts;
import com.aidlc.worker.stagegraph.StageGraphLoader;
import io.temporal.failure.ApplicationFailure;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/** Giai đoạn 0 (0.1, 0.2, 0.3) và sổ sách của orchestrator. Không dùng LLM. */
@Component
public class OrchestratorActivitiesImpl implements OrchestratorActivities {

    private static final Logger log = LoggerFactory.getLogger(OrchestratorActivitiesImpl.class);

    static final String INPUT_DOCUMENTS_FILE = "aidlc-docs/record/input-documents.md";
    static final String DETECTION_FILE = "aidlc-docs/workspace-detection.md";

    private final WorkerProperties props;
    private final JobFiles files;
    private final IntegrationClients integrations;

    public OrchestratorActivitiesImpl(WorkerProperties props, JobFiles files, IntegrationClients integrations) {
        this.props = props;
        this.files = files;
        this.integrations = integrations;
    }

    @Override
    public StageGraph loadStageGraph() {
        try {
            return StageGraphLoader.load(props.skillsDirectory());
        } catch (IllegalStateException | UncheckedIOException e) {
            throw ApplicationFailure.newNonRetryableFailureWithCause(e.getMessage(), Failures.INVALID_GRAPH, e);
        }
    }

    @Override
    public StepOutcome runCodeStep(StepRunInput in) {
        try {
            return switch (in.step().id()) {
                case "0.1" -> scaffold(in);
                case "0.2" -> detect(in);
                case "0.3" -> initializeState(in);
                case "2.8c" -> phaseCheck(in);
                default -> throw ApplicationFailure.newNonRetryableFailure(
                        "no code handler for step " + in.step().id(), Failures.INVALID_GRAPH);
            };
        } catch (IntegrationException e) {
            throw Failures.from(e);
        }
    }

    /** 0.1: audit ban đầu + nội dung tài liệu đầu vào người dùng chỉ định (Confluence). */
    private StepOutcome scaffold(StepRunInput in) {
        JobInput job = in.job();
        var audit = List.of(new ProgressInput.AuditEntry(Instant.now(), job.requestedBy(), "STARTED",
                "cycle " + job.cycle() + "; " + job.inputDocuments().size() + " input document(s)"));
        List<ArtifactRef> out = new ArrayList<>();
        out.add(write(in, ProgressRenderer.AUDIT_FILE, ProgressRenderer.audit(job, audit)));

        StringBuilder md = new StringBuilder("# Tài liệu đầu vào\n\n");
        md.append("## Ý định\n\n").append(job.intent()).append("\n\n");
        if (job.inputDocuments().isEmpty()) {
            md.append("Người dùng không chỉ định tài liệu Confluence.\n");
        } else {
            var confluence = integrations.confluence(job.orgId());
            for (String pageId : job.inputDocuments()) {
                Optional<ConfluencePage> page;
                try {
                    page = confluence.getPage(pageId);
                } catch (IntegrationException e) {
                    if (e.kind() != IntegrationException.Kind.NOT_FOUND && e.kind() != IntegrationException.Kind.FORBIDDEN) {
                        throw e;
                    }
                    page = Optional.empty();
                }
                if (page.isEmpty()) {
                    md.append("## Trang ").append(pageId).append("\n\nKhông đọc được trang (không tồn tại hoặc không có quyền).\n\n");
                } else {
                    ConfluencePage p = page.get();
                    md.append("## ").append(p.title()).append(" (").append(pageId).append(")\n\n")
                            .append("Nguồn: ").append(p.url()).append("\n\n")
                            .append(p.body() == null ? "" : p.body()).append("\n\n");
                }
            }
        }
        out.add(write(in, INPUT_DOCUMENTS_FILE, md.toString()));
        return new StepOutcome(out, null, null, null, "workspace scaffolded");
    }

    /** 0.2: checkout base branch, quét manifest; loại dự án khai báo thắng kết quả quét. */
    private StepOutcome detect(StepRunInput in) {
        JobInput job = in.job();
        WorkspaceScanner.Result scan = job.repository() == null
                ? new WorkspaceScanner.Result(0, List.of(), Map.of())
                : scanRepository(job.orgId(), job.repository());
        ProjectType detected = scan.hasCode() ? ProjectType.BROWNFIELD : ProjectType.GREENFIELD;
        ProjectType declared = job.profile().declaredType();
        ProjectType effective = declared != null ? declared : detected;

        Map<String, String> stack = new LinkedHashMap<>(job.profile().defaultTechStack());
        boolean stackDetected = !scan.techStack().isEmpty();
        if (stackDetected) {
            if (scan.techStack().containsKey("be.language")) {
                stack.remove("be.runtime");
            }
            stack.putAll(scan.techStack());
        }

        StringBuilder md = new StringBuilder("# Workspace detection\n\n");
        md.append("| Mục | Giá trị |\n| --- | --- |\n");
        md.append("| Repo | ").append(job.repository() == null ? "(không có)" : job.repository().fullName()
                + "@" + job.repository().baseBranch()).append(" |\n");
        md.append("| Số file code | ").append(scan.codeFiles()).append(" |\n");
        md.append("| Kết quả quét | ").append(detected).append(" |\n");
        md.append("| Người dùng khai báo | ").append(declared == null ? "(không)" : declared).append(" |\n");
        md.append("| Loại dự án | ").append(effective).append(" |\n");
        md.append("| Manifest | ").append(scan.manifests().isEmpty() ? "(không có)" : String.join(", ", scan.manifests())).append(" |\n");
        md.append("\n## Tech stack").append(stackDetected ? " (phát hiện từ manifest)" : " (mặc định của project, 3.2 sẽ chốt)")
                .append("\n\n");
        stack.forEach((k, v) -> md.append("- `").append(k).append("`: ").append(v).append("\n"));

        Map<String, Object> facts = new LinkedHashMap<>();
        facts.put(Facts.WORKSPACE_TYPE, effective.name());
        facts.put(Facts.WORKSPACE_DETECTED_TYPE, detected.name());
        facts.put(Facts.WORKSPACE_HAS_CODE, effective == ProjectType.BROWNFIELD);
        return new StepOutcome(List.of(write(in, DETECTION_FILE, md.toString())), facts, stack, null,
                effective + (declared != null && declared != detected ? " (declared; scan says " + detected + ")" : ""));
    }

    private WorkspaceScanner.Result scanRepository(String orgId, RepositoryRef repo) {
        GitHubClient github = integrations.github(orgId);
        Path dir = TempDirs.create(props.workDirectory(), "scan-");
        try (GitWorkspace ws = GitWorkspace.checkout(github.remote(repo), repo.baseBranch(), repo.baseBranch(), dir)) {
            return WorkspaceScanner.scan(ws.dir());
        } finally {
            TempDirs.deleteRecursively(dir);
        }
    }

    /**
     * 2.8c: khi 2.8 bị bỏ qua (1 unit, không có API công khai), orchestrator tự ghi
     * {@code phase-check-inception.md}: bước nào đã chạy / bỏ qua, output bước đã chạy có đủ không.
     */
    private StepOutcome phaseCheck(StepRunInput in) {
        StageGraph graph = StageGraphLoader.load(props.skillsDirectory());
        StringBuilder md = new StringBuilder("# Phase check · Inception\n\n");
        md.append("> Do orchestrator ghi vì bước 2.8 Contract Design không chạy (một unit, không có API công khai).\n\n");
        md.append("| Bước | Tên | Trạng thái | Output |\n| --- | --- | --- | --- |\n");
        List<String> missing = new ArrayList<>();
        for (StageStep s : StageGraphs.topologicalOrder(graph.requirementGathering())) {
            if (s.id().equals(in.step().id())) {
                continue;
            }
            boolean ran = in.workspace().values().stream().anyMatch(r -> r.stepId().equals(s.id()));
            long present = s.outputs().stream().filter(o -> in.workspace().containsKey(o)).count();
            if (ran) {
                s.outputs().stream().filter(o -> !in.workspace().containsKey(o)).forEach(missing::add);
            }
            md.append("| ").append(s.id()).append(" | ").append(s.name()).append(" | ")
                    .append(ran ? "đã chạy" : "không chạy").append(" | ")
                    .append(present).append("/").append(s.outputs().size()).append(" |\n");
        }
        Object units = in.facts().get(Facts.UNITS_COUNT);
        md.append("\n- Số unit: ").append(units == null ? "?" : units).append("\n");
        md.append("- Kết luận: ").append(missing.isEmpty() ? "đủ output, sẵn sàng sang Construction."
                : "thiếu " + missing).append("\n");
        return new StepOutcome(List.of(write(in, in.step().outputs().get(0), md.toString())), null, null, null,
                missing.isEmpty() ? "inception complete" : "missing " + missing.size() + " output(s)");
    }

    /** 0.3: kế hoạch bước theo điều kiện hiện biết; bước còn phụ thuộc kết quả sau (units.count) ghi "xét sau". */
    private StepOutcome initializeState(StepRunInput in) {
        StageGraph graph = StageGraphLoader.load(props.skillsDirectory());
        List<ProgressInput.StepState> steps = new ArrayList<>();
        for (StageStep s : StageGraphs.topologicalOrder(graph.requirementGathering())) {
            String status;
            if (s.id().equals(in.step().id())) {
                status = "running";
            } else if (in.workspace().values().stream().anyMatch(r -> r.stepId().equals(s.id()))) {
                status = "completed";
            } else {
                try {
                    status = ConditionEvaluator.test(s.condition(), in.facts()) ? "planned" : "skipped (condition)";
                } catch (ConditionEvaluator.UnknownVariableException e) {
                    status = "planned (decided after " + e.variable() + " is known)";
                }
            }
            steps.add(new ProgressInput.StepState(s.id(), s.name(), status, 0));
        }
        String summary = in.facts().getOrDefault(Facts.WORKSPACE_TYPE, "?") + " · " + in.techStack();
        String md = ProgressRenderer.state(in.job(), JobState.REQUIREMENT_GATHERING, 0, steps, summary);
        return new StepOutcome(List.of(write(in, ProgressRenderer.STATE_FILE, md)), null, null, null, "state initialised");
    }

    @Override
    public Map<String, ArtifactRef> recordProgress(ProgressInput in) {
        JobInput job = in.job();
        Map<String, ArtifactRef> out = new LinkedHashMap<>();
        out.put(ProgressRenderer.STATE_FILE, files.write(job.jobId(), "0.3", null, ProgressRenderer.STATE_FILE,
                ProgressRenderer.state(job, in.state(), in.documentRevision(), in.steps(), in.workspaceSummary()),
                in.workspace().get(ProgressRenderer.STATE_FILE)));
        out.put(ProgressRenderer.AUDIT_FILE, files.write(job.jobId(), "0.1", null, ProgressRenderer.AUDIT_FILE,
                ProgressRenderer.audit(job, in.audit()), in.workspace().get(ProgressRenderer.AUDIT_FILE)));
        return out;
    }

    private ArtifactRef write(StepRunInput in, String path, String content) {
        return files.write(in.job().jobId(), in.step().id(), in.unitId(), path, content, in.workspace().get(path));
    }

}
