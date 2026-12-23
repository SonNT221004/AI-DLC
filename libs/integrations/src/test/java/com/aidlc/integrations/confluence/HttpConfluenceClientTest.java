package com.aidlc.integrations.confluence;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.containing;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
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

class HttpConfluenceClientTest extends WireMockSupport {

    static final String API = "/ex/confluence/cloud-1/wiki/rest/api";
    HttpConfluenceClient client;
    PageUpsert req = new PageUpsert("SHOP", "[SHOP] Intent statement", "# Intent\n\nBán hàng online", null);

    @BeforeEach
    void setUp() {
        client = new HttpConfluenceClient(http, baseUrl(), "cloud-1", "https://acme.atlassian.net", "tok-1");
    }

    static String page(String id, int version, String sha, Integer propVersion) {
        String props = sha == null ? "{}" : """
                {"aidlc": {"key": "aidlc", "value": {"sha256": "%s"}, "version": {"number": %d}}}""".formatted(sha, propVersion);
        return """
                {"id": "%s", "title": "[SHOP] Intent statement", "space": {"key": "SHOP"},
                 "version": {"number": %d}, "body": {"storage": {"value": "<h1>Intent</h1>"}},
                 "metadata": {"properties": %s},
                 "_links": {"base": "https://acme.atlassian.net/wiki", "webui": "/spaces/SHOP/pages/%s"}}""".formatted(id, version, props, id);
    }

    @Test
    void createsPageWhenTitleIsNewAndStoresContentHash() {
        stubFor(get(urlPathEqualTo(API + "/content")).willReturn(okJson("{\"results\": []}")));
        stubFor(post(urlPathEqualTo(API + "/content")).willReturn(okJson(page("42", 1, null, null))));
        stubFor(post(urlPathEqualTo(API + "/content/42/property")).willReturn(okJson("{}")));

        ConfluencePage p = client.upsertPage(req);

        assertThat(p.id()).isEqualTo("42");
        assertThat(p.changed()).isTrue();
        assertThat(p.url()).isEqualTo("https://acme.atlassian.net/wiki/spaces/SHOP/pages/42");
        assertThat(p.contentSha()).isEqualTo(req.contentSha());
        verify(getRequestedFor(urlPathEqualTo(API + "/content"))
                .withHeader("Authorization", equalTo("Bearer tok-1"))
                .withQueryParam("spaceKey", equalTo("SHOP"))
                .withQueryParam("title", equalTo("[SHOP] Intent statement")));
        verify(postRequestedFor(urlPathEqualTo(API + "/content"))
                .withRequestBody(matchingJsonPath("$.space.key", equalTo("SHOP")))
                .withRequestBody(matchingJsonPath("$.body.storage.representation", equalTo("storage")))
                .withRequestBody(matchingJsonPath("$.body.storage.value", containing("<h1>Intent</h1>"))));
        verify(postRequestedFor(urlPathEqualTo(API + "/content/42/property"))
                .withRequestBody(equalToJson("{\"key\": \"aidlc\", \"value\": {\"sha256\": \"" + req.contentSha() + "\"}}")));
    }

    @Test
    void sameContentDoesNotCreateNewVersion() {
        stubFor(get(urlPathEqualTo(API + "/content"))
                .willReturn(okJson("{\"results\": [" + page("42", 3, req.contentSha(), 1) + "]}")));

        ConfluencePage p = client.upsertPage(req);

        assertThat(p.changed()).isFalse();
        assertThat(p.version()).isEqualTo(3);
        verify(0, putRequestedFor(urlPathEqualTo(API + "/content/42")));
        verify(0, postRequestedFor(urlPathEqualTo(API + "/content")));
    }

    @Test
    void changedContentUpdatesPageAndPropertyWithNextVersions() {
        stubFor(get(urlPathEqualTo(API + "/content")).willReturn(okJson("{\"results\": [" + page("42", 3, "old", 2) + "]}")));
        stubFor(put(urlPathEqualTo(API + "/content/42")).willReturn(okJson(page("42", 4, null, null))));
        stubFor(put(urlPathEqualTo(API + "/content/42/property/aidlc")).willReturn(okJson("{}")));

        ConfluencePage p = client.upsertPage(req);

        assertThat(p.changed()).isTrue();
        assertThat(p.version()).isEqualTo(4);
        verify(putRequestedFor(urlPathEqualTo(API + "/content/42"))
                .withRequestBody(matchingJsonPath("$.version.number", equalTo("4"))));
        verify(putRequestedFor(urlPathEqualTo(API + "/content/42/property/aidlc"))
                .withRequestBody(matchingJsonPath("$.version.number", equalTo("3")))
                .withRequestBody(matchingJsonPath("$.value.sha256", equalTo(req.contentSha()))));
    }

    @Test
    void createRaceFallsBackToUpdate() {
        // Lần tìm đầu chưa thấy, tạo bị 400 vì title đã có (lần trước đã tạo), lần tìm sau thấy trang.
        stubFor(get(urlPathEqualTo(API + "/content")).inScenario("race").whenScenarioStateIs("Started")
                .willReturn(okJson("{\"results\": []}")).willSetStateTo("exists"));
        stubFor(get(urlPathEqualTo(API + "/content")).inScenario("race").whenScenarioStateIs("exists")
                .willReturn(okJson("{\"results\": [" + page("42", 1, "other", 1) + "]}")));
        stubFor(post(urlPathEqualTo(API + "/content")).willReturn(aResponse().withStatus(400)
                .withBody("{\"message\": \"A page with this title already exists\"}")));
        stubFor(put(urlPathEqualTo(API + "/content/42")).willReturn(okJson(page("42", 2, null, null))));
        stubFor(put(urlPathEqualTo(API + "/content/42/property/aidlc")).willReturn(okJson("{}")));

        assertThat(client.upsertPage(req).version()).isEqualTo(2);
    }

    @Test
    void getPageReturnsEmptyOn404() {
        stubFor(get(urlPathEqualTo(API + "/content/7")).willReturn(aResponse().withStatus(404)));
        assertThat(client.getPage("7")).isEmpty();
    }

    @Test
    void errorsAreClassifiedForRetry() {
        stubFor(get(urlPathEqualTo(API + "/content")).willReturn(aResponse().withStatus(503)));
        assertThatThrownBy(() -> client.findPage("SHOP", "x"))
                .isInstanceOfSatisfying(IntegrationException.class, e -> {
                    assertThat(e.kind()).isEqualTo(Kind.UNAVAILABLE);
                    assertThat(e.retryable()).isTrue();
                });

        stubFor(get(urlPathEqualTo(API + "/content")).willReturn(aResponse().withStatus(401).withBody("{\"message\":\"Unauthorized\"}")));
        assertThatThrownBy(() -> client.findPage("SHOP", "x"))
                .isInstanceOfSatisfying(IntegrationException.class, e -> {
                    assertThat(e.kind()).isEqualTo(Kind.UNAUTHORIZED);
                    assertThat(e.retryable()).isFalse();
                    assertThat(e.getMessage()).doesNotContain("tok-1");
                });
    }
}
