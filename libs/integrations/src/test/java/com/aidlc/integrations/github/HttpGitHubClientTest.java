package com.aidlc.integrations.github;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.matchingJsonPath;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.patch;
import static com.github.tomakehurst.wiremock.client.WireMock.patchRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.stubFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.verify;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.aidlc.contracts.workflow.RepositoryRef;
import com.aidlc.integrations.IntegrationException;
import com.aidlc.integrations.IntegrationException.Kind;
import com.aidlc.integrations.WireMockSupport;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class HttpGitHubClientTest extends WireMockSupport {

    static final RepositoryRef REPO = new RepositoryRef("acme", "shop", "main");
    static final String BRANCH = "aidlc/7c9e6679-7425-40de-944b-e07fc1f90ae7";
    HttpGitHubClient client;

    @BeforeEach
    void setUp() {
        client = new HttpGitHubClient(http, baseUrl(), "https://github.com", "ghu-1");
    }

    static String pr(int number, String title, String labels) {
        return """
                {"number": %d, "html_url": "https://github.com/acme/shop/pull/%d", "state": "open", "merged": false,
                 "title": "%s", "head": {"ref": "%s", "sha": "abc"}, "base": {"ref": "main"}, "labels": %s}"""
                .formatted(number, number, title, BRANCH, labels);
    }

    @Test
    void createsPullRequestAndAddsLabels() {
        stubFor(get(urlPathEqualTo("/repos/acme/shop/pulls")).willReturn(okJson("[]")));
        stubFor(post(urlPathEqualTo("/repos/acme/shop/pulls")).willReturn(okJson(pr(5, "AIDLC job", "[]"))));
        stubFor(post(urlPathEqualTo("/repos/acme/shop/issues/5/labels")).willReturn(okJson("[{\"name\": \"aidlc\"}]")));

        PullRequest p = client.upsertPullRequest(new PullRequestUpsert(REPO, BRANCH, null, "AIDLC job", "body", List.of("aidlc")));

        assertThat(p.number()).isEqualTo(5);
        assertThat(p.created()).isTrue();
        assertThat(p.labels()).containsExactly("aidlc");
        verify(getRequestedFor(urlPathEqualTo("/repos/acme/shop/pulls"))
                .withHeader("Authorization", equalTo("Bearer ghu-1"))
                .withHeader("X-GitHub-Api-Version", equalTo("2022-11-28"))
                .withQueryParam("head", equalTo("acme:" + BRANCH))
                .withQueryParam("state", equalTo("open")));
        verify(postRequestedFor(urlPathEqualTo("/repos/acme/shop/pulls"))
                .withRequestBody(equalToJson("{\"title\": \"AIDLC job\", \"head\": \"" + BRANCH + "\", \"base\": \"main\", \"body\": \"body\"}")));
    }

    @Test
    void updatesExistingOpenPullRequest() {
        stubFor(get(urlPathEqualTo("/repos/acme/shop/pulls")).willReturn(okJson("[" + pr(5, "old", "[]") + "]")));
        stubFor(patch(urlPathEqualTo("/repos/acme/shop/pulls/5")).willReturn(okJson(pr(5, "new", "[]"))));

        PullRequest p = client.upsertPullRequest(new PullRequestUpsert(REPO, BRANCH, null, "new", "b2", List.of()));

        assertThat(p.created()).isFalse();
        assertThat(p.title()).isEqualTo("new");
        verify(patchRequestedFor(urlPathEqualTo("/repos/acme/shop/pulls/5")).withRequestBody(matchingJsonPath("$.body", equalTo("b2"))));
        verify(0, postRequestedFor(urlPathEqualTo("/repos/acme/shop/pulls")));
    }

    @Test
    void createRaceFindsExistingPullRequest() {
        stubFor(get(urlPathEqualTo("/repos/acme/shop/pulls")).inScenario("r").whenScenarioStateIs("Started")
                .willReturn(okJson("[]")).willSetStateTo("exists"));
        stubFor(get(urlPathEqualTo("/repos/acme/shop/pulls")).inScenario("r").whenScenarioStateIs("exists")
                .willReturn(okJson("[" + pr(5, "t", "[]") + "]")));
        stubFor(post(urlPathEqualTo("/repos/acme/shop/pulls")).willReturn(aResponse().withStatus(422)
                .withBody("{\"message\": \"Validation Failed\", \"errors\": [{\"message\": \"A pull request already exists\"}]}")));
        stubFor(patch(urlPathEqualTo("/repos/acme/shop/pulls/5")).willReturn(okJson(pr(5, "t", "[]"))));

        assertThat(client.upsertPullRequest(new PullRequestUpsert(REPO, BRANCH, null, "t", "", List.of())).number()).isEqualTo(5);
    }

    @Test
    void branchHeadHandlesMissingBranchAndSlashInName() {
        stubFor(get(urlPathEqualTo("/repos/acme/shop/git/ref/heads/" + BRANCH)).willReturn(okJson("{\"object\": {\"sha\": \"def\"}}")));
        stubFor(get(urlPathEqualTo("/repos/acme/shop/git/ref/heads/nope")).willReturn(aResponse().withStatus(404)));

        assertThat(client.branchHead(REPO, BRANCH)).contains("def");
        assertThat(client.branchHead(REPO, "nope")).isEmpty();
    }

    @Test
    void createTagIsIdempotentForSameSha() {
        stubFor(post(urlPathEqualTo("/repos/acme/shop/git/refs")).willReturn(aResponse().withStatus(422)
                .withBody("{\"message\": \"Reference already exists\"}")));
        stubFor(get(urlPathEqualTo("/repos/acme/shop/git/ref/tags/aidlc-v1")).willReturn(okJson("{\"object\": {\"sha\": \"abc\"}}")));

        client.createTag(REPO, "aidlc-v1", "abc");
        assertThatThrownBy(() -> client.createTag(REPO, "aidlc-v1", "zzz"))
                .isInstanceOfSatisfying(IntegrationException.class, e -> assertThat(e.kind()).isEqualTo(Kind.CONFLICT));
        verify(2, postRequestedFor(urlPathEqualTo("/repos/acme/shop/git/refs"))
                .withRequestBody(matchingJsonPath("$.ref", equalTo("refs/tags/aidlc-v1"))));
    }

    @Test
    void forbiddenWithExhaustedRateLimitIsRetryable() {
        stubFor(get(urlPathEqualTo("/repos/acme/shop")).willReturn(aResponse().withStatus(403).withHeader("x-ratelimit-remaining", "0")));
        assertThatThrownBy(() -> client.getRepository(REPO))
                .isInstanceOfSatisfying(IntegrationException.class, e -> assertThat(e.retryable()).isTrue());

        stubFor(get(urlPathEqualTo("/repos/acme/shop")).willReturn(aResponse().withStatus(403)));
        assertThatThrownBy(() -> client.getRepository(REPO))
                .isInstanceOfSatisfying(IntegrationException.class, e -> assertThat(e.kind()).isEqualTo(Kind.FORBIDDEN));
    }

    @Test
    void remoteUsesInstallationTokenForGitOverHttps() {
        GitRemote r = client.remote(REPO);
        assertThat(r.uri()).isEqualTo("https://github.com/acme/shop.git");
        assertThat(r.username()).isEqualTo("x-access-token");
        assertThat(r.password()).isEqualTo("ghu-1");
        assertThat(r.toString()).doesNotContain("ghu-1");
    }
}
