package com.aidlc.contracts.workflow.signal;

import static com.aidlc.contracts.support.Checks.notBlank;
import static com.aidlc.contracts.support.Checks.notNull;

import com.aidlc.contracts.report.FixRoute;

/**
 * Con người trả lời "Human Ask" khi job BLOCKED.
 *
 * @param action      cách xử lý
 * @param route       bắt buộc khi REROUTE
 * @param guidance    hướng dẫn cho agent (truyền vào bước chạy lại) hoặc null
 * @param resolvedBy  user id
 */
public record ResolveBlocked(BlockedAction action, FixRoute route, String guidance, String resolvedBy) {

    public ResolveBlocked {
        notNull(action, "action");
        notBlank(resolvedBy, "resolvedBy");
        if (action == BlockedAction.REROUTE && route == null) {
            throw new IllegalArgumentException("route is required when action is REROUTE");
        }
    }
}
