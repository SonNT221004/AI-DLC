package com.aidlc.backend.connection.internal;

import com.aidlc.backend.connection.api.ConnectionView;
import com.aidlc.backend.platform.security.CurrentUser;
import com.aidlc.backend.platform.security.Role;
import com.aidlc.contracts.connection.ConnectionProvider;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
class ConnectionController {

    private final ConnectionService service;

    ConnectionController(ConnectionService service) {
        this.service = service;
    }

    @GetMapping("/api/orgs/{orgId}/connections")
    List<ConnectionView> list(@PathVariable UUID orgId) {
        CurrentUser.requireOrg(orgId);
        return service.list(orgId);
    }

    /** Admin bắt đầu kết nối; web app chuyển trình duyệt tới {@code authorizationUrl}. */
    @PostMapping("/api/orgs/{orgId}/connections/{provider}/authorize")
    ConnectionService.Authorization authorize(@PathVariable UUID orgId, @PathVariable ConnectionProvider provider) {
        var user = CurrentUser.requireOrg(orgId, Role.ADMIN);
        return service.startAuthorization(orgId, provider, user.userId());
    }

    @DeleteMapping("/api/orgs/{orgId}/connections/{provider}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void disconnect(@PathVariable UUID orgId, @PathVariable ConnectionProvider provider) {
        CurrentUser.requireOrg(orgId, Role.ADMIN);
        service.disconnect(orgId, provider);
    }

    /**
     * Provider chuyển trình duyệt về đây. Công khai (không có JWT): xác thực bằng state dùng một lần
     * đã gắn org + user lúc bắt đầu.
     */
    @GetMapping("/api/connections/oauth/callback")
    ConnectionView callback(@RequestParam(required = false) String state,
            @RequestParam(required = false) String code,
            @RequestParam(required = false) String error) {
        return service.complete(state, code, error);
    }
}
