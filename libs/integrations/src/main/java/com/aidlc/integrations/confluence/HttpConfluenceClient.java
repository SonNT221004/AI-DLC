package com.aidlc.integrations.confluence;

import com.aidlc.integrations.IntegrationException;
import com.aidlc.integrations.IntegrationException.Kind;
import com.aidlc.integrations.http.HttpSupport;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.http.MediaType;
import org.springframework.web.client.RestClient;

/**
 * Confluence Cloud REST v1 qua OAuth 3LO: {@code <api>/ex/confluence/<cloudId>/wiki/rest/api}.
 *
 * <p>sha256 của Markdown nguồn lưu trong content property {@value #PROPERTY_KEY}, để upsert lặp lại
 * với nội dung giống hệt không tạo version mới.
 */
public class HttpConfluenceClient implements ConfluenceClient {

    static final String SYSTEM = "confluence";
    static final String PROPERTY_KEY = "aidlc";
    private static final String EXPAND = "version,space,body.storage,metadata.properties." + PROPERTY_KEY;

    private final RestClient http;
    private final String siteUrl;

    /**
     * @param apiBaseUrl  {@code https://api.atlassian.com}
     * @param siteUrl     {@code https://x.atlassian.net} (dựng link khi response không có {@code _links.base})
     */
    public HttpConfluenceClient(HttpSupport support, String apiBaseUrl, String cloudId, String siteUrl, String accessToken) {
        this.http = support.client(apiBaseUrl + HttpSupport.path("ex", "confluence", cloudId, "wiki", "rest", "api"), accessToken);
        this.siteUrl = siteUrl;
    }

    @Override
    public Optional<ConfluencePage> getPage(String pageId) {
        try {
            JsonNode page = HttpSupport.call(SYSTEM, "get page " + pageId, () -> http.get()
                    .uri(b -> b.path(HttpSupport.path("content", pageId)).queryParam("expand", EXPAND).build())
                    .accept(MediaType.APPLICATION_JSON)
                    .retrieve()
                    .body(JsonNode.class));
            return Optional.of(toPage(page, false));
        } catch (IntegrationException e) {
            if (e.kind() == Kind.NOT_FOUND) {
                return Optional.empty();
            }
            throw e;
        }
    }

    @Override
    public Optional<ConfluencePage> findPage(String spaceKey, String title) {
        return find(spaceKey, title).map(p -> toPage(p, false));
    }

    @Override
    public ConfluencePage upsertPage(PageUpsert req) {
        Optional<JsonNode> existing = find(req.spaceKey(), req.title());
        if (existing.isEmpty()) {
            try {
                JsonNode created = create(req);
                writeProperty(created.path("id").asText(), req.contentSha(), null);
                return toPage(created, true).withSha(req.contentSha());
            } catch (IntegrationException e) {
                // Hai lần tạo đồng thời (hoặc lần trước đã tạo nhưng mất response): title đã tồn tại.
                if (e.kind() != Kind.INVALID && e.kind() != Kind.CONFLICT) {
                    throw e;
                }
                existing = find(req.spaceKey(), req.title());
                if (existing.isEmpty()) {
                    throw e;
                }
            }
        }
        JsonNode page = existing.get();
        String currentSha = page.path("metadata").path("properties").path(PROPERTY_KEY).path("value").path("sha256").asText(null);
        if (req.contentSha().equals(currentSha)) {
            return toPage(page, false);
        }
        JsonNode updated = update(page, req);
        JsonNode prop = page.path("metadata").path("properties").path(PROPERTY_KEY);
        Integer propVersion = prop.isMissingNode() || prop.isNull() ? null : prop.path("version").path("number").asInt(1);
        writeProperty(updated.path("id").asText(), req.contentSha(), propVersion);
        return toPage(updated, true).withSha(req.contentSha());
    }

    private Optional<JsonNode> find(String spaceKey, String title) {
        JsonNode result = HttpSupport.call(SYSTEM, "find page '" + title + "'", () -> http.get()
                .uri(b -> b.path("/content")
                        .queryParam("type", "page")
                        .queryParam("spaceKey", "{space}")
                        .queryParam("title", "{title}")
                        .queryParam("expand", EXPAND)
                        .queryParam("limit", 1)
                        .build(spaceKey, title))
                .accept(MediaType.APPLICATION_JSON)
                .retrieve()
                .body(JsonNode.class));
        JsonNode results = result == null ? null : result.path("results");
        return results == null || !results.isArray() || results.isEmpty() ? Optional.empty() : Optional.of(results.get(0));
    }

    private JsonNode create(PageUpsert req) {
        Map<String, Object> body = new HashMap<>();
        body.put("type", "page");
        body.put("title", req.title());
        body.put("space", Map.of("key", req.spaceKey()));
        body.put("body", storage(req.markdown()));
        if (req.parentId() != null) {
            body.put("ancestors", List.of(Map.of("id", req.parentId())));
        }
        return HttpSupport.call(SYSTEM, "create page '" + req.title() + "'", () -> http.post()
                .uri("/content")
                .contentType(MediaType.APPLICATION_JSON)
                .accept(MediaType.APPLICATION_JSON)
                .body(body)
                .retrieve()
                .body(JsonNode.class));
    }

    private JsonNode update(JsonNode page, PageUpsert req) {
        String id = page.path("id").asText();
        int version = page.path("version").path("number").asInt(1);
        Map<String, Object> body = new HashMap<>();
        body.put("id", id);
        body.put("type", "page");
        body.put("title", req.title());
        body.put("space", Map.of("key", req.spaceKey()));
        body.put("version", Map.of("number", version + 1, "message", "AIDLC update"));
        body.put("body", storage(req.markdown()));
        if (req.parentId() != null) {
            body.put("ancestors", List.of(Map.of("id", req.parentId())));
        }
        return HttpSupport.call(SYSTEM, "update page " + id, () -> http.put()
                .uri(HttpSupport.path("content", id))
                .contentType(MediaType.APPLICATION_JSON)
                .accept(MediaType.APPLICATION_JSON)
                .body(body)
                .retrieve()
                .body(JsonNode.class));
    }

    /** Tạo (POST) hoặc cập nhật (PUT, version + 1) content property chứa sha256. */
    private void writeProperty(String pageId, String sha, Integer currentVersion) {
        Map<String, Object> value = Map.of("sha256", sha);
        if (currentVersion == null) {
            HttpSupport.run(SYSTEM, "create property of page " + pageId, () -> http.post()
                    .uri(HttpSupport.path("content", pageId, "property"))
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(Map.of("key", PROPERTY_KEY, "value", value))
                    .retrieve()
                    .toBodilessEntity());
        } else {
            HttpSupport.run(SYSTEM, "update property of page " + pageId, () -> http.put()
                    .uri(HttpSupport.path("content", pageId, "property", PROPERTY_KEY))
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(Map.of("key", PROPERTY_KEY, "value", value, "version", Map.of("number", currentVersion + 1)))
                    .retrieve()
                    .toBodilessEntity());
        }
    }

    private static Map<String, Object> storage(String markdown) {
        return Map.of("storage", Map.of("value", MarkdownStorage.toStorage(markdown), "representation", "storage"));
    }

    private ConfluencePage toPage(JsonNode p, boolean changed) {
        JsonNode links = p.path("_links");
        String base = links.path("base").asText(siteUrl == null ? "" : siteUrl + "/wiki");
        String url = base + links.path("webui").asText("/pages/viewpage.action?pageId=" + p.path("id").asText());
        JsonNode body = p.path("body").path("storage").path("value");
        String sha = p.path("metadata").path("properties").path(PROPERTY_KEY).path("value").path("sha256").asText(null);
        return new ConfluencePage(
                p.path("id").asText(),
                p.path("space").path("key").asText(null),
                p.path("title").asText(),
                p.path("version").path("number").asInt(1),
                url,
                body.isMissingNode() || body.isNull() ? null : body.asText(),
                sha,
                changed);
    }
}
