package com.aidlc.backend.platform.security;

import com.aidlc.backend.platform.web.ApiException;
import java.util.Arrays;
import java.util.UUID;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

/**
 * User của request hiện tại, đọc từ JWT (backend tự verify, không gọi lại module User).
 *
 * @param userId claim {@code sub}
 * @param orgId  claim {@code org}: token gắn với đúng một org
 * @param role   claim {@code role}
 */
public record CurrentUser(UUID userId, UUID orgId, Role role) {

    public static CurrentUser get() {
        var auth = SecurityContextHolder.getContext().getAuthentication();
        if (!(auth instanceof JwtAuthenticationToken token)) {
            throw ApiException.unauthorized("authentication required");
        }
        return fromJwt(token.getToken());
    }

    public static CurrentUser fromJwt(Jwt jwt) {
        try {
            return new CurrentUser(
                    UUID.fromString(jwt.getSubject()),
                    UUID.fromString(jwt.getClaimAsString(JwtClaims.ORG)),
                    Role.valueOf(jwt.getClaimAsString(JwtClaims.ROLE)));
        } catch (RuntimeException e) {
            throw ApiException.unauthorized("malformed token");
        }
    }

    /**
     * Đảm bảo token thuộc org trên path và có một trong các role. Không có role nào = mọi thành viên.
     * Token của org khác → 404 (không tiết lộ org tồn tại).
     */
    public static CurrentUser requireOrg(UUID orgId, Role... roles) {
        CurrentUser user = get();
        if (!user.orgId.equals(orgId)) {
            throw ApiException.notFound("org not found");
        }
        if (roles.length > 0 && user.role != Role.ADMIN && Arrays.stream(roles).noneMatch(r -> r == user.role)) {
            throw ApiException.forbidden("requires role " + Arrays.toString(roles));
        }
        return user;
    }

    public boolean isAdmin() {
        return role == Role.ADMIN;
    }
}
