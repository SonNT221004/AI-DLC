package com.aidlc.backend.connection.internal;

import com.aidlc.contracts.connection.ConnectionProvider;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "oauth_state", schema = "connection")
class OAuthState {

    @Id
    private String state;

    @Column(name = "org_id", nullable = false)
    private UUID orgId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private ConnectionProvider provider;

    @Column(name = "user_id", nullable = false)
    private UUID userId;

    @Column(name = "redirect_uri", nullable = false)
    private String redirectUri;

    @Column(name = "expires_at", nullable = false)
    private Instant expiresAt;

    protected OAuthState() {
    }

    OAuthState(String state, UUID orgId, ConnectionProvider provider, UUID userId, String redirectUri, Instant expiresAt) {
        this.state = state;
        this.orgId = orgId;
        this.provider = provider;
        this.userId = userId;
        this.redirectUri = redirectUri;
        this.expiresAt = expiresAt;
    }

    String state() {
        return state;
    }

    UUID orgId() {
        return orgId;
    }

    ConnectionProvider provider() {
        return provider;
    }

    UUID userId() {
        return userId;
    }

    String redirectUri() {
        return redirectUri;
    }

    Instant expiresAt() {
        return expiresAt;
    }
}
