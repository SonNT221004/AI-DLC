package com.aidlc.backend.connection.internal;

import com.aidlc.backend.platform.web.ApiException;
import java.net.URI;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.util.UriComponentsBuilder;

/**
 * "Trang đồng ý" giả của provider fake: đồng ý ngay và chuyển về callback kèm code.
 * Chỉ có khi {@code aidlc.connections.mode=fake}. Chỉ chuyển về đúng callback đã cấu hình
 * (không thành open redirect).
 */
@RestController
@ConditionalOnProperty(name = "aidlc.connections.mode", havingValue = "fake", matchIfMissing = true)
class FakeAuthorizeController {

    private final ConnectionProperties props;

    FakeAuthorizeController(ConnectionProperties props) {
        this.props = props;
    }

    @GetMapping(FakeOAuthClient.AUTHORIZE_PATH)
    ResponseEntity<Void> authorize(@RequestParam String state, @RequestParam("redirect_uri") String redirectUri) {
        if (!props.callbackUrl().equals(redirectUri)) {
            throw ApiException.badRequest("redirect_uri does not match the configured callback");
        }
        URI location = UriComponentsBuilder.fromUriString(redirectUri)
                .queryParam("code", FakeOAuthClient.CODE_PREFIX + state.substring(0, Math.min(8, state.length())))
                .queryParam("state", state)
                .encode()
                .build()
                .toUri();
        return ResponseEntity.status(HttpStatus.FOUND).location(location).build();
    }
}
