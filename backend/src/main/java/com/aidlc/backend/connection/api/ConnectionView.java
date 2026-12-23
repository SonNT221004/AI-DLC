package com.aidlc.backend.connection.api;

import com.aidlc.contracts.connection.ConnectionProvider;
import java.time.Instant;
import java.util.UUID;

/**
 * Thông tin kết nối, không có token.
 *
 * @param secretRef path trong SecretStore chứa token
 */
public record ConnectionView(
        UUID id,
        UUID orgId,
        ConnectionProvider provider,
        ConnectionStatus status,
        String externalAccount,
        String siteUrl,
        String scopes,
        String secretRef,
        UUID connectedBy,
        Instant updatedAt) {
}
