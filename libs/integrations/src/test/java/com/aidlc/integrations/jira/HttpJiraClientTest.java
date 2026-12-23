package com.aidlc.integrations.jira;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.containing;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.matchingJsonPath;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.put;
import static com.github.tomakehurst.wiremock.client.WireMock.putRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.stubFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.verify;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.aidlc.integrations.IntegrationException;
import com.aidlc.integrations.IntegrationException.Kind;
import com.aidlc.integrations.WireMockSupport;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class HttpJiraClientTest extends WireMockSupport {

    static final String API = "/ex/jira/cloud-1/rest/api/3";
    HttpJiraClient client;

    @BeforeEach
    void setUp() {
        client = new HttpJiraClient(http, baseUrl(), "cloud-1", "https://acme.atlassian.net", "tok-1");
    }

    static String issue(String key, String type, String status, String parent) {
        return """
                {"id": "100", "key": "%s", "fields": {"summary": "S", "status": {"name": "%s"},
                 "issuetype": {"name": "%s"}, "parent": %s}}""".formatted(key, status, type,
                parent == null ? "null" : "{\"key\": \"" + parent + "\"}");
    }

    @Test
    void createsEpicWithIdempotencyLabelWhenNoneExists() {
        String label = IssueUpsert.label("job-1:epic");
        stubFor(post(urlPathEqualTo(API + "/search/jql")).willReturn(okJson("{\"issues\": []}")));
        stubFor(post(urlPathEqualTo(API + "/issue")).willReturn(okJson("{\"id\": \"100\", \"key\": \"SHOP-1\"}")));
        stubFor(get(urlPathEqualTo(API + "/issue/SHOP-1")).willReturn(okJson(issue("SHOP-1", "Epic", "To Do", null))));

        JiraIssue epic = client.upsertEpic("SHOP", "job-1:epic", "Online shop", "Dòng 1\nDòng 2\n\nĐoạn 2");

        assertThat(epic.key()).isEqualTo("SHOP-1");
        assertThat(epic.created()).isTrue();
        assertThat(epic.url()).isEqualTo("https://acme.atlassian.net/browse/SHOP-1");
        verify(postRequestedFor(urlPathEqualTo(API + "/search/jql"))
                .withHeader("Authorization", equalTo("Bearer tok-1"))
                .withRequestBody(matchingJsonPath("$.jql", containing("labels = \"" + label + "\""))));
        verify(postRequestedFor(urlPathEqualTo(API + "/issue"))
                .withRequestBody(matchingJsonPath("$.fields.issuetype.name", equalTo("Epic")))
                .withRequestBody(matchingJsonPath("$.fields.labels[0]", equalTo(label)))
                .withRequestBody(matchingJsonPath("$.fields.description.type", equalTo("doc")))
                .withRequestBody(matchingJsonPath("$.fields.description.content.length()", equalTo("2"))));
    }

    @Test
    void existingIssueIsUpdatedNotDuplicated() {
        stubFor(post(urlPathEqualTo(API + "/search/jql")).willReturn(okJson("{\"issues\": [" + issue("SHOP-2", "Task", "To Do", "SHOP-1") + "]}")));
        stubFor(put(urlPathEqualTo(API + "/issue/SHOP-2")).willReturn(aResponse().withStatus(204)));
        stubFor(get(urlPathEqualTo(API + "/issue/SHOP-2")).willReturn(okJson(issue("SHOP-2", "Task", "To Do", "SHOP-1"))));

        JiraIssue task = client.upsertTask("SHOP", "job-1:unit-a", "Unit A", "desc", "SHOP-1");

        assertThat(task.created()).isFalse();
        assertThat(task.parentKey()).isEqualTo("SHOP-1");
        verify(putRequestedFor(urlPathEqualTo(API + "/issue/SHOP-2")).withRequestBody(matchingJsonPath("$.fields.summary", equalTo("Unit A"))));
        verify(0, postRequestedFor(urlPathEqualTo(API + "/issue")));
    }

    @Test
    void taskIsCreatedUnderEpic() {
        stubFor(post(urlPathEqualTo(API + "/search/jql")).willReturn(okJson("{\"issues\": []}")));
        stubFor(post(urlPathEqualTo(API + "/issue")).willReturn(okJson("{\"id\": \"101\", \"key\": \"SHOP-2\"}")));
        stubFor(get(urlPathEqualTo(API + "/issue/SHOP-2")).willReturn(okJson(issue("SHOP-2", "Task", "To Do", "SHOP-1"))));

        client.upsertTask("SHOP", "job-1:unit-a", "Unit A", "desc", "SHOP-1");

        verify(postRequestedFor(urlPathEqualTo(API + "/issue")).withRequestBody(matchingJsonPath("$.fields.parent.key", equalTo("SHOP-1"))));
    }

    @Test
    void transitionUsesMatchingTransitionAndSkipsWhenAlreadyThere() {
        stubFor(get(urlPathEqualTo(API + "/issue/SHOP-2")).inScenario("t").whenScenarioStateIs("Started")
                .willReturn(okJson(issue("SHOP-2", "Task", "To Do", null))));
        stubFor(get(urlPathEqualTo(API + "/issue/SHOP-2/transitions")).willReturn(okJson("""
                {"transitions": [{"id": "11", "name": "Start", "to": {"name": "In Progress"}},
                                 {"id": "31", "name": "Finish", "to": {"name": "Done"}}]}""")));
        stubFor(post(urlPathEqualTo(API + "/issue/SHOP-2/transitions")).inScenario("t")
                .willReturn(aResponse().withStatus(204)).willSetStateTo("moved"));
        stubFor(get(urlPathEqualTo(API + "/issue/SHOP-2")).inScenario("t").whenScenarioStateIs("moved")
                .willReturn(okJson(issue("SHOP-2", "Task", "In Progress", null))));

        assertThat(client.transition("SHOP-2", "in progress").status()).isEqualTo("In Progress");
        verify(postRequestedFor(urlPathEqualTo(API + "/issue/SHOP-2/transitions"))
                .withRequestBody(matchingJsonPath("$.transition.id", equalTo("11"))));

        client.transition("SHOP-2", "In Progress");
        verify(1, postRequestedFor(urlPathEqualTo(API + "/issue/SHOP-2/transitions")));
    }

    @Test
    void unknownTransitionIsNotRetryable() {
        stubFor(get(urlPathEqualTo(API + "/issue/SHOP-2")).willReturn(okJson(issue("SHOP-2", "Task", "To Do", null))));
        stubFor(get(urlPathEqualTo(API + "/issue/SHOP-2/transitions")).willReturn(okJson("{\"transitions\": []}")));
        assertThatThrownBy(() -> client.transition("SHOP-2", "Done"))
                .isInstanceOfSatisfying(IntegrationException.class, e -> {
                    assertThat(e.kind()).isEqualTo(Kind.INVALID);
                    assertThat(e.retryable()).isFalse();
                });
    }

    @Test
    void rateLimitIsRetryable() {
        stubFor(post(urlPathEqualTo(API + "/search/jql")).willReturn(aResponse().withStatus(429).withHeader("Retry-After", "5")));
        assertThatThrownBy(() -> client.findByIdempotencyKey("SHOP", "k"))
                .isInstanceOfSatisfying(IntegrationException.class, e -> assertThat(e.kind()).isEqualTo(Kind.RATE_LIMITED));
    }
}
