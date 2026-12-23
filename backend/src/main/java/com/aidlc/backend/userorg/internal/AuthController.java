package com.aidlc.backend.userorg.internal;

import com.aidlc.backend.platform.security.CurrentUser;
import com.aidlc.backend.platform.security.JwtKeys;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
class AuthController {

    record SignupRequest(
            @NotBlank @Size(max = 200) String orgName,
            @NotBlank @Email @Size(max = 320) String email,
            @NotBlank @Size(max = 200) String displayName,
            @NotBlank @Size(min = 8, max = 200) String password) {
    }

    record SignupResponse(UUID orgId, UUID userId) {
    }

    record TokenRequest(@NotBlank String email, @NotBlank String password, UUID orgId) {
    }

    record TokenResponse(String accessToken, String tokenType, Instant expiresAt) {
    }

    record MeResponse(UUID userId, UUID orgId, String role) {
    }

    private final UserOrgService service;
    private final JwtKeys keys;

    AuthController(UserOrgService service, JwtKeys keys) {
        this.service = service;
        this.keys = keys;
    }

    /** Đăng ký org mới; người đăng ký thành ADMIN của org. */
    @PostMapping("/api/signup")
    @ResponseStatus(HttpStatus.CREATED)
    SignupResponse signup(@Valid @RequestBody SignupRequest req) {
        var r = service.signup(req.orgName(), req.email(), req.displayName(), req.password());
        return new SignupResponse(r.orgId(), r.userId());
    }

    @PostMapping("/api/auth/token")
    TokenResponse token(@Valid @RequestBody TokenRequest req) {
        var t = service.token(req.email(), req.password(), req.orgId());
        return new TokenResponse(t.accessToken(), "Bearer", t.expiresAt());
    }

    /** Public key cho gateway (và service khác) tự verify JWT. */
    @GetMapping("/api/auth/jwks.json")
    Map<String, Object> jwks() {
        return keys.publicJwkSet().toJSONObject();
    }

    @GetMapping("/api/me")
    MeResponse me() {
        var u = CurrentUser.get();
        return new MeResponse(u.userId(), u.orgId(), u.role().name());
    }
}
