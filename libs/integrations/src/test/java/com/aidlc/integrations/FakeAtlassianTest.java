package com.aidlc.integrations;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.aidlc.integrations.IntegrationException.Kind;
import com.aidlc.integrations.confluence.ConfluencePage;
import com.aidlc.integrations.confluence.FakeConfluenceClient;
import com.aidlc.integrations.confluence.MarkdownStorage;
import com.aidlc.integrations.confluence.PageUpsert;
import com.aidlc.integrations.jira.Adf;
import com.aidlc.integrations.jira.FakeJiraClient;
import com.aidlc.integrations.jira.JiraIssue;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class FakeAtlassianTest {

    static final String SITE = "https://fake-site.atlassian.local";

    @Test
    void fakeConfluenceUpsertIsIdempotentByTitleAndContent() {
        var confluence = new FakeConfluenceClient(SITE);
        ConfluencePage v1 = confluence.upsertPage(new PageUpsert("SHOP", "Intent", "# A", null));
        ConfluencePage same = confluence.upsertPage(new PageUpsert("SHOP", "Intent", "# A", null));
        ConfluencePage v2 = confluence.upsertPage(new PageUpsert("SHOP", "Intent", "# B", null));
        ConfluencePage other = confluence.upsertPage(new PageUpsert("SHOP", "Scope", "x", v1.id()));

        assertThat(v1.changed()).isTrue();
        assertThat(same.changed()).isFalse();
        assertThat(same.version()).isEqualTo(1);
        assertThat(v2.id()).isEqualTo(v1.id());
        assertThat(v2.version()).isEqualTo(2);
        assertThat(other.id()).isNotEqualTo(v1.id());
        assertThat(v1.url()).isEqualTo(SITE + "/wiki/spaces/SHOP/pages/" + v1.id());
        assertThat(confluence.findPage("SHOP", "Intent")).get().extracting(ConfluencePage::body).isEqualTo("<h1>B</h1>");
        assertThat(confluence.getPage(v1.id())).isPresent();
        assertThat(confluence.pages()).hasSize(2);
        assertThatThrownBy(() -> confluence.upsertPage(new PageUpsert("SHOP", "Orphan", "x", "missing")))
                .isInstanceOfSatisfying(IntegrationException.class, e -> assertThat(e.kind()).isEqualTo(Kind.INVALID));
    }

    @Test
    void fakeJiraUpsertIsIdempotentByKeyAndSupportsTransitions() {
        var jira = new FakeJiraClient(SITE);
        JiraIssue epic = jira.upsertEpic("SHOP", "job-1:epic", "Online shop", "d");
        JiraIssue again = jira.upsertEpic("SHOP", "job-1:epic", "Online shop v2", "d2");
        JiraIssue task = jira.upsertTask("SHOP", "job-1:unit-a", "Unit A", "", epic.key());

        assertThat(epic.created()).isTrue();
        assertThat(again.created()).isFalse();
        assertThat(again.key()).isEqualTo(epic.key()).isEqualTo("SHOP-1");
        assertThat(again.summary()).isEqualTo("Online shop v2");
        assertThat(task.key()).isEqualTo("SHOP-2");
        assertThat(task.parentKey()).isEqualTo("SHOP-1");
        assertThat(task.status()).isEqualTo(FakeJiraClient.TODO);
        assertThat(task.url()).isEqualTo(SITE + "/browse/SHOP-2");
        assertThat(jira.findByIdempotencyKey("SHOP", "job-1:unit-a")).get().extracting(JiraIssue::key).isEqualTo("SHOP-2");
        assertThat(jira.findByIdempotencyKey("OTHER", "job-1:unit-a")).isEmpty();

        assertThat(jira.transition("SHOP-2", "in progress").status()).isEqualTo(FakeJiraClient.IN_PROGRESS);
        assertThat(jira.transition("SHOP-2", "Done").status()).isEqualTo(FakeJiraClient.DONE);
        assertThatThrownBy(() -> jira.transition("SHOP-2", "Archived"))
                .isInstanceOfSatisfying(IntegrationException.class, e -> assertThat(e.kind()).isEqualTo(Kind.INVALID));
        assertThatThrownBy(() -> jira.transition("SHOP-99", "Done"))
                .isInstanceOfSatisfying(IntegrationException.class, e -> assertThat(e.kind()).isEqualTo(Kind.NOT_FOUND));
        assertThatThrownBy(() -> jira.upsertTask("SHOP", "k", "s", "", "SHOP-99"))
                .isInstanceOfSatisfying(IntegrationException.class, e -> assertThat(e.kind()).isEqualTo(Kind.INVALID));
    }

    @Test
    void markdownBecomesWellFormedStorageAndRawHtmlIsEscaped() {
        String storage = MarkdownStorage.toStorage("""
                # Tiêu đề

                Đoạn có **đậm** và <script>alert(1)</script>

                | A | B |
                |---|---|
                | 1 | 2 |

                ---
                """);
        assertThat(storage).contains("<h1>Tiêu đề</h1>", "<strong>đậm</strong>", "&lt;script&gt;", "<table>", "<hr />");
        assertThat(storage).doesNotContain("<script>");
    }

    @Test
    @SuppressWarnings("unchecked")
    void adfSplitsParagraphsAndLines() {
        Map<String, Object> doc = Adf.document("a\nb\n\n\nc");
        List<Map<String, Object>> paragraphs = (List<Map<String, Object>>) doc.get("content");
        assertThat(doc).containsEntry("type", "doc").containsEntry("version", 1);
        assertThat(paragraphs).hasSize(2);
        assertThat((List<Map<String, Object>>) paragraphs.get(0).get("content"))
                .extracting(m -> m.get("type")).containsExactly("text", "hardBreak", "text");
        assertThat((List<?>) Adf.document("  ").get("content")).isEmpty();
    }
}
