package com.aidlc.integrations.auth;

import com.aidlc.contracts.connection.ConnectionProvider;
import com.aidlc.contracts.connection.ConnectionSecrets;
import com.aidlc.integrations.IntegrationException;
import com.aidlc.integrations.IntegrationException.Kind;
import com.aidlc.shared.secrets.SecretStore;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Đọc token từ {@link SecretStore} theo {@link ConnectionSecrets#path}. Token còn dưới
 * {@link #REFRESH_SKEW} là refresh và ghi lại. Khóa theo path trong một process; nhiều worker cùng
 * refresh một token xoay vòng có thể làm một bên thất bại (xem decisions.md).
 */
public class SecretStoreCredentialsProvider implements CredentialsProvider {

    static final Duration REFRESH_SKEW = Duration.ofMinutes(2);

    private final SecretStore store;
    private final OAuthTokenRefresher refresher;
    private final Clock clock;
    private final Map<String, Object> locks = new ConcurrentHashMap<>();

    public SecretStoreCredentialsProvider(SecretStore store, OAuthTokenRefresher refresher, Clock clock) {
        this.store = store;
        this.refresher = refresher;
        this.clock = clock;
    }

    @Override
    public Credentials get(String orgId, ConnectionProvider provider) {
        String path = ConnectionSecrets.path(orgId, provider);
        String system = OAuthTokenRefresher.system(provider);
        synchronized (locks.computeIfAbsent(path, p -> new Object())) {
            Map<String, String> secret = store.get(path).orElseThrow(() ->
                    new IntegrationException(system, Kind.NOT_CONNECTED, "org " + orgId + " has no " + provider + " connection"));
            if (secret.get(ConnectionSecrets.ACCESS_TOKEN) == null) {
                throw new IntegrationException(system, Kind.NOT_CONNECTED, "connection secret has no access token");
            }
            Instant expiresAt = expiresAt(secret);
            if (expiresAt != null && !clock.instant().plus(REFRESH_SKEW).isBefore(expiresAt)) {
                secret = refresher.refresh(provider, secret);
                store.put(path, secret);
            }
            return toCredentials(provider, secret);
        }
    }

    private static Instant expiresAt(Map<String, String> secret) {
        String v = secret.get(ConnectionSecrets.EXPIRES_AT);
        if (v == null || v.isBlank()) {
            return null;
        }
        try {
            return Instant.parse(v);
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    static Credentials toCredentials(ConnectionProvider provider, Map<String, String> s) {
        return new Credentials(provider, s.get(ConnectionSecrets.ACCESS_TOKEN), s.get(ConnectionSecrets.SITE_URL),
                s.get(ConnectionSecrets.CLOUD_ID), s.get(ConnectionSecrets.ACCOUNT), s.get(ConnectionSecrets.MODE),
                expiresAt(s));
    }
}
