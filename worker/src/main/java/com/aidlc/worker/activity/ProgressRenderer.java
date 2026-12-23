package com.aidlc.worker.activity;

import com.aidlc.contracts.workflow.JobInput;
import com.aidlc.contracts.workflow.JobState;
import java.util.List;

/** Nội dung {@code aidlc-state.md} và {@code audit/audit.md}. Tất định theo đầu vào. */
final class ProgressRenderer {

    static final String STATE_FILE = "aidlc-docs/aidlc-state.md";
    static final String AUDIT_FILE = "aidlc-docs/audit/audit.md";

    private ProgressRenderer() {
    }

    static String state(JobInput job, JobState state, int documentRevision, List<ProgressInput.StepState> steps,
            String detection) {
        StringBuilder md = new StringBuilder("# AIDLC state\n\n");
        md.append("| Mục | Giá trị |\n| --- | --- |\n");
        md.append("| Job | `").append(job.jobId()).append("` |\n");
        md.append("| Project | `").append(job.projectId()).append("` |\n");
        md.append("| Cycle | ").append(job.cycle()).append(" |\n");
        md.append("| Trạng thái | ").append(state).append(" |\n");
        md.append("| Bản tài liệu | ").append(documentRevision).append(" |\n");
        if (detection != null) {
            md.append("| Workspace | ").append(detection).append(" |\n");
        }
        md.append("\n## Các bước\n\n| Bước | Tên | Trạng thái | Số lần chạy |\n| --- | --- | --- | --- |\n");
        for (ProgressInput.StepState s : steps) {
            md.append("| ").append(s.id()).append(" | ").append(s.name()).append(" | ").append(s.status())
                    .append(" | ").append(s.runs()).append(" |\n");
        }
        return md.toString();
    }

    static String audit(JobInput job, List<ProgressInput.AuditEntry> entries) {
        StringBuilder md = new StringBuilder("# Audit\n\n");
        md.append("- Job: `").append(job.jobId()).append("`\n");
        md.append("- Người yêu cầu: `").append(job.requestedBy()).append("`\n\n");
        md.append("| Thời điểm (UTC) | Ai | Hành động | Chi tiết |\n| --- | --- | --- | --- |\n");
        for (ProgressInput.AuditEntry e : entries) {
            md.append("| ").append(e.at()).append(" | ").append(cell(e.actor())).append(" | ").append(cell(e.action()))
                    .append(" | ").append(cell(e.detail())).append(" |\n");
        }
        return md.toString();
    }

    private static String cell(String s) {
        return s == null ? "" : s.replace("|", "\\|").replace("\n", " ");
    }
}
