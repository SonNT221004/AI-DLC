package com.aidlc.backend.connection.internal;

import com.aidlc.contracts.connection.ConnectionProvider;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/** Tra client theo provider. */
class OAuthClients {

    private final Map<ConnectionProvider, OAuthProviderClient> byProvider = new EnumMap<>(ConnectionProvider.class);

    OAuthClients(List<OAuthProviderClient> clients) {
        clients.forEach(c -> byProvider.put(c.provider(), c));
        for (ConnectionProvider p : ConnectionProvider.values()) {
            if (!byProvider.containsKey(p)) {
                throw new IllegalStateException("no OAuth client for " + p);
            }
        }
    }

    OAuthProviderClient get(ConnectionProvider provider) {
        return byProvider.get(provider);
    }
}
