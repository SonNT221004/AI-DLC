package com.aidlc.integrations.confluence;

import com.aidlc.integrations.IntegrationException;
import com.aidlc.integrations.IntegrationException.Kind;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/** Confluence giả trong bộ nhớ, cùng ngữ nghĩa idempotent với bản thật. Mỗi org một instance. */
public class FakeConfluenceClient implements ConfluenceClient {

    private final String siteUrl;
    private final AtomicLong ids = new AtomicLong(100_000);
    private final Map<String, ConfluencePage> byId = new ConcurrentHashMap<>();
    private final Map<String, String> idByTitle = new ConcurrentHashMap<>();

    public FakeConfluenceClient(String siteUrl) {
        this.siteUrl = siteUrl;
    }

    @Override
    public Optional<ConfluencePage> getPage(String pageId) {
        return Optional.ofNullable(byId.get(pageId)).map(FakeConfluenceClient::unchanged);
    }

    @Override
    public Optional<ConfluencePage> findPage(String spaceKey, String title) {
        return Optional.ofNullable(idByTitle.get(key(spaceKey, title))).map(byId::get).map(FakeConfluenceClient::unchanged);
    }

    @Override
    public synchronized ConfluencePage upsertPage(PageUpsert req) {
        if (req.parentId() != null && !byId.containsKey(req.parentId())) {
            throw new IntegrationException("confluence", Kind.INVALID, 400, "parent page " + req.parentId() + " not found", null);
        }
        String sha = req.contentSha();
        String id = idByTitle.get(key(req.spaceKey(), req.title()));
        ConfluencePage current = id == null ? null : byId.get(id);
        if (current != null && sha.equals(current.contentSha())) {
            return unchanged(current);
        }
        String pageId = id == null ? String.valueOf(ids.incrementAndGet()) : id;
        var page = new ConfluencePage(pageId, req.spaceKey(), req.title(), current == null ? 1 : current.version() + 1,
                siteUrl + "/wiki/spaces/" + req.spaceKey() + "/pages/" + pageId, MarkdownStorage.toStorage(req.markdown()),
                sha, true);
        byId.put(pageId, page);
        idByTitle.put(key(req.spaceKey(), req.title()), pageId);
        return page;
    }

    /** Mọi trang hiện có (để test / trang dev xem). */
    public List<ConfluencePage> pages() {
        return new ArrayList<>(byId.values());
    }

    private static ConfluencePage unchanged(ConfluencePage p) {
        return new ConfluencePage(p.id(), p.spaceKey(), p.title(), p.version(), p.url(), p.body(), p.contentSha(), false);
    }

    private static String key(String space, String title) {
        return space + "\u0000" + title;
    }
}
