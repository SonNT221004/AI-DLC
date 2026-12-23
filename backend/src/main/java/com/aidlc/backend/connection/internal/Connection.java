package com.aidlc.backend.connection.internal;

import com.aidlc.backend.connection.api.ConnectionStatus;
import com.aidlc.backend.connection.api.ConnectionView;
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
@Table(name = "connection", schema = "connection")
class Connection {

    @Id
    private UUID id;

    @Column(name = "org_id", nullable = false)
    private UUID orgId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private ConnectionProvider provider;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private ConnectionStatus status;

    @Column(name = "external_account")
    private String externalAccount;

    @Column(name = "site_url")
    private String siteUrl;

    @Column(name = "scopes")
    private String scopes;

    @Column(name = "secret_ref", nullable = false)
    private String secretRef;

    @Column(name = "connected_by", nullable = false)
    private UUID connectedBy;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected Connection() {
    }

    Connection(UUID orgId, ConnectionProvider provider, String secretRef, Instant now) {
        this.id = UUID.randomUUID();
        this.orgId = orgId;
        this.provider = provider;
        this.secretRef = secretRef;
        this.createdAt = now;
        this.updatedAt = now;
        this.status = ConnectionStatus.CONNECTED;
    }

    void connected(String account, String site, String scopeList, UUID by, Instant now) {
        this.status = ConnectionStatus.CONNECTED;
        this.externalAccount = account;
        this.siteUrl = site;
        this.scopes = scopeList;
        this.connectedBy = by;
        this.updatedAt = now;
    }

    ConnectionView view() {
        return new ConnectionView(id, orgId, provider, status, externalAccount, siteUrl, scopes, secretRef,
                connectedBy, updatedAt);
    }
}
