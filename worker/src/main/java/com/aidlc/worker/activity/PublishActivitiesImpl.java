package com.aidlc.worker.activity;

import com.aidlc.contracts.workflow.ArtifactRef;
import com.aidlc.contracts.workflow.JobInput;
import com.aidlc.integrations.IntegrationException;
import com.aidlc.integrations.confluence.ConfluenceClient;
import com.aidlc.integrations.confluence.ConfluencePage;
import com.aidlc.integrations.confluence.PageUpsert;
import com.aidlc.integrations.IntegrationClients;
import com.aidlc.integrations.jira.JiraClient;
import com.aidlc.integrations.jira.JiraIssue;
import com.aidlc.worker.files.JobFiles;
import com.aidlc.worker.stagegraph.UnitSpec;
import io.temporal.activity.Activity;
import io.temporal.activity.ActivityExecutionContext;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.stereotype.Component;

/**
 * Đẩy tài liệu lên Confluence và đồng bộ epic/task Jira.
 *
 * <p>Title trang cố định theo (path, job) nên mỗi lần đẩy lại là cập nhật đúng trang cũ; nội dung không
 * đổi thì Confluence không có version mới. Jira dùng khóa {@code <jobId>:epic} và {@code <jobId>:<unitId>}.
 */
@Component
public class PublishActivitiesImpl implements PublishActivities {

    static final String UNIT_OF_WORK_FILE = "aidlc-docs/inception/unit-of-work.md";

    private final IntegrationClients integrations;
    private final JobFiles files;

    public PublishActivitiesImpl(IntegrationClients integrations, JobFiles files) {
        this.integrations = integrations;
        this.files = files;
    }

    static String rootTitle(JobInput job) {
        return "AIDLC job " + job.jobId();
    }

    static String pageTitle(JobInput job, String path) {
        String name = path.startsWith("aidlc-docs/") ? path.substring("aidlc-docs/".length()) : path;
        String title = name + " · " + job.jobId();
        return title.length() > 255 ? title.substring(title.length() - 255) : title;
    }

    @Override
    public PublishedPages publishDocuments(PublishDocumentsInput in) {
        JobInput job = in.job();
        String space = job.confluenceSpace();
        if (space == null || space.isBlank()) {
            throw Failures.config("project has no Confluence space");
        }
        ActivityExecutionContext ctx = Activity.getExecutionContext();
        try {
            ConfluenceClient confluence = integrations.confluence(job.orgId());
            StringBuilder index = new StringBuilder("# AIDLC · tài liệu job\n\n");
            index.append("- Job: `").append(job.jobId()).append("` (cycle ").append(job.cycle()).append(")\n");
            index.append("- Bản tài liệu: ").append(in.documentRevision()).append("\n\n");
            index.append("## Ý định\n\n").append(job.intent()).append("\n\n## Tài liệu\n\n");
            in.documents().forEach(d -> index.append("- ").append(pageTitle(job, d.path())).append("\n"));

            int changed = 0;
            ConfluencePage root = confluence.upsertPage(new PageUpsert(space, rootTitle(job), index.toString(), null));
            changed += root.changed() ? 1 : 0;
            Map<String, String> pages = new LinkedHashMap<>();
            pages.put(PublishedPages.INDEX, root.url());
            int i = 0;
            for (ArtifactRef doc : in.documents()) {
                String content = files.require(doc);
                String markdown = markdown(doc.path(), content);
                ConfluencePage page = confluence.upsertPage(new PageUpsert(space, pageTitle(job, doc.path()), markdown, root.id()));
                changed += page.changed() ? 1 : 0;
                pages.put(doc.path(), page.url());
                ctx.heartbeat(++i);
            }
            return new PublishedPages(pages, changed);
        } catch (IntegrationException e) {
            throw Failures.from(e);
        }
    }

    @Override
    public JiraSynced syncJira(SyncJiraInput in) {
        JobInput job = in.job();
        String project = job.jiraProject();
        if (project == null || project.isBlank()) {
            throw Failures.config("project has no Jira project key");
        }
        try {
            JiraClient jira = integrations.jira(job.orgId());
            String epicDescription = "Job AIDLC " + job.jobId() + " (cycle " + job.cycle() + ").\n\n"
                    + "Ý định: " + job.intent() + "\n\n"
                    + "Tài liệu: " + in.pages().getOrDefault(PublishedPages.INDEX, "(chưa có)");
            JiraIssue epic = jira.upsertEpic(project, job.jobId() + ":epic", "AIDLC: " + firstLine(job.intent()), epicDescription);
            Map<String, String> tasks = new LinkedHashMap<>();
            for (UnitSpec unit : in.units()) {
                String description = "Unit " + unit.id() + " của job " + job.jobId() + ".\n\n"
                        + (unit.dependsOn().isEmpty() ? "Không phụ thuộc unit khác." : "Phụ thuộc: " + String.join(", ", unit.dependsOn()) + ".")
                        + "\n\n" + (unit.stories().isEmpty() ? "" : "Story: " + String.join(", ", unit.stories()) + "\n\n")
                        + "Mô tả unit: " + in.pages().getOrDefault(UNIT_OF_WORK_FILE, "(chưa có)");
                JiraIssue task = jira.upsertTask(project, job.jobId() + ":" + unit.id(), unit.name(), description, epic.key());
                tasks.put(unit.id(), task.key());
            }
            return new JiraSynced(epic.key(), epic.url(), tasks);
        } catch (IntegrationException e) {
            throw Failures.from(e);
        }
    }

    /** Markdown giữ nguyên; file khác (JSON, YAML, .feature) hiển thị trong khối code. */
    static String markdown(String path, String content) {
        if (path.endsWith(".md")) {
            return content;
        }
        String ext = path.substring(path.lastIndexOf('.') + 1);
        String lang = switch (ext) {
            case "json" -> "json";
            case "yaml", "yml" -> "yaml";
            case "feature" -> "gherkin";
            default -> "";
        };
        return "```" + lang + "\n" + content + "\n```\n";
    }

    private static String firstLine(String s) {
        String line = s.strip().lines().findFirst().orElse(s);
        return line.length() > 200 ? line.substring(0, 200) + "…" : line;
    }
}
