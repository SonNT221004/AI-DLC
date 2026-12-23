package com.aidlc.backend.userorg.internal;

import com.aidlc.backend.platform.security.Role;
import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import java.io.Serializable;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "membership", schema = "user_org")
class Membership {

    @Embeddable
    record Key(@Column(name = "org_id") UUID orgId, @Column(name = "user_id") UUID userId) implements Serializable {
    }

    @EmbeddedId
    private Key id;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Role role;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    protected Membership() {
    }

    Membership(UUID orgId, UUID userId, Role role, Instant createdAt) {
        this.id = new Key(orgId, userId);
        this.role = role;
        this.createdAt = createdAt;
    }

    UUID orgId() {
        return id.orgId();
    }

    UUID userId() {
        return id.userId();
    }

    Role role() {
        return role;
    }

    void changeRole(Role newRole) {
        this.role = newRole;
    }
}
