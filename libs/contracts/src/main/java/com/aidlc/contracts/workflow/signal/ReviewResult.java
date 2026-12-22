package com.aidlc.contracts.workflow.signal;

import static com.aidlc.contracts.support.Checks.notBlank;
import static com.aidlc.contracts.support.Checks.notNull;
import static com.aidlc.contracts.support.Checks.orEmpty;

import java.util.List;

/**
 * Kết quả review Pull Request.
 *
 * @param decision     quyết định
 * @param route        bắt buộc khi CHANGES_REQUESTED; null với quyết định khác
 * @param reviewer     login GitHub hoặc user id
 * @param comment      nội dung review (truyền cho agent khi sửa)
 * @param unitIds      unit cần sửa; rỗng = mọi unit
 * @param source       nơi phát sinh: {@code github-webhook} hoặc {@code web-app}
 * @param deliveryId   id delivery của webhook (hoặc id request) để workflow bỏ qua signal trùng
 */
public record ReviewResult(
        ReviewDecision decision,
        ReviewRoute route,
        String reviewer,
        String comment,
        List<String> unitIds,
        String source,
        String deliveryId) {

    public ReviewResult {
        notNull(decision, "decision");
        notBlank(reviewer, "reviewer");
        notBlank(deliveryId, "deliveryId");
        if (decision == ReviewDecision.CHANGES_REQUESTED && route == null) {
            throw new IllegalArgumentException("route is required when decision is CHANGES_REQUESTED");
        }
        if (decision != ReviewDecision.CHANGES_REQUESTED) {
            route = null;
        }
        unitIds = orEmpty(unitIds);
        source = source == null || source.isBlank() ? "web-app" : source;
    }
}
