package com.aidlc.backend.connection.api;

import com.aidlc.contracts.connection.ConnectionProvider;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface ConnectionApi {

    Optional<ConnectionView> find(UUID orgId, ConnectionProvider provider);

    List<ConnectionView> list(UUID orgId);

    /** Org đã kết nối provider (trạng thái CONNECTED). */
    default boolean isConnected(UUID orgId, ConnectionProvider provider) {
        return find(orgId, provider).filter(c -> c.status() == ConnectionStatus.CONNECTED).isPresent();
    }
}
