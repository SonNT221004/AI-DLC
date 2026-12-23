package com.aidlc.backend.connection.internal;

import com.aidlc.backend.connection.api.ConnectionApi;
import com.aidlc.backend.connection.api.ConnectionView;
import com.aidlc.backend.platform.web.ApiException;
import com.aidlc.contracts.connection.ConnectionProvider;
import com.aidlc.contracts.connection.ConnectionSecrets;
import com.aidlc.shared.secrets.SecretStore;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class ConnectionService implements ConnectionApi {

    record Authorization(String authorizationUrl, String state, Instant expiresAt) {
    }

    private final ConnectionRepository connections;
    private final OAuthStateRepository states;
    private final OAuthClients clients;
    private final SecretStore secrets;
    private final ConnectionProperties props;
    private final Clock clock;
    private final SecureRandom random = new SecureRandom();

    ConnectionService(ConnectionRepository connections, OAuthStateRepository states, OAuthClients clients,
            SecretStore secrets, ConnectionProperties props, Clock clock) {
        this.connections = connections;
        this.states = states;
        this.clients = clients;
        this.secrets = secrets;
        this.props = props;
        this.clock = clock;
    }

    /** Bước 1: tạo state dùng một lần, trả URL cho trình duyệt đi tới trang đồng ý của provider. */
    @Transactional
    Authorization startAuthorization(UUID orgId, ConnectionProvider provider, UUID userId) {
        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        String state = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        Instant expiresAt = clock.instant().plus(props.stateTtl());
        String redirectUri = props.callbackUrl();
        states.save(new OAuthState(state, orgId, provider, userId, redirectUri, expiresAt));
        return new Authorization(clients.get(provider).authorizationUrl(state, redirectUri), state, expiresAt);
    }

    /**
     * Bước 2 (callback): kiểm tra state (một lần, chưa hết hạn), đổi code lấy token, lưu token vào
     * SecretStore và ghi kết nối (chỉ giữ path). Lỗi nghiệp vụ không rollback, nên state đã dùng
     * vẫn bị xóa kể cả khi callback thất bại.
     */
    @Transactional(noRollbackFor = ApiException.class)
    ConnectionView complete(String state, String code, String error) {
        if (state == null || state.isBlank()) {
            throw ApiException.badRequest("missing state");
        }
        OAuthState s = states.findById(state).orElseThrow(() -> ApiException.badRequest("unknown or used state"));
        states.delete(s);
        if (s.expiresAt().isBefore(clock.instant())) {
            throw ApiException.badRequest("authorization expired; start again");
        }
        if (error != null && !error.isBlank()) {
            throw ApiException.badRequest("provider denied authorization: " + error);
        }
        if (code == null || code.isBlank()) {
            throw ApiException.badRequest("missing code");
        }
        OAuthProviderClient client = clients.get(s.provider());
        OAuthGrant grant = client.exchange(code, s.redirectUri());

        String path = ConnectionSecrets.path(s.orgId().toString(), s.provider());
        Map<String, String> secret = new HashMap<>(grant.extra());
        secret.put(ConnectionSecrets.ACCESS_TOKEN, grant.accessToken());
        putIfNotNull(secret, ConnectionSecrets.REFRESH_TOKEN, grant.refreshToken());
        putIfNotNull(secret, ConnectionSecrets.EXPIRES_AT, grant.expiresAt() == null ? null : grant.expiresAt().toString());
        putIfNotNull(secret, ConnectionSecrets.SCOPE, grant.scope());
        putIfNotNull(secret, ConnectionSecrets.ACCOUNT, grant.externalAccount());
        putIfNotNull(secret, ConnectionSecrets.SITE_URL, grant.siteUrl());
        secret.put(ConnectionSecrets.MODE, client.mode());
        secrets.put(path, secret);

        Instant now = clock.instant();
        Connection c = connections.find(s.orgId(), s.provider())
                .orElseGet(() -> new Connection(s.orgId(), s.provider(), path, now));
        c.connected(grant.externalAccount(), grant.siteUrl(), grant.scope(), s.userId(), now);
        return connections.save(c).view();
    }

    /** Ngắt kết nối: xóa token khỏi SecretStore và xóa bản ghi. */
    @Transactional
    void disconnect(UUID orgId, ConnectionProvider provider) {
        Connection c = connections.find(orgId, provider).orElseThrow(() -> ApiException.notFound("not connected"));
        secrets.delete(c.view().secretRef());
        connections.delete(c);
    }

    @Scheduled(fixedDelayString = "PT5M", initialDelayString = "PT1M")
    @Transactional
    void purgeExpiredStates() {
        states.deleteExpired(clock.instant());
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<ConnectionView> find(UUID orgId, ConnectionProvider provider) {
        return connections.find(orgId, provider).map(Connection::view);
    }

    @Override
    @Transactional(readOnly = true)
    public List<ConnectionView> list(UUID orgId) {
        return connections.findByOrg(orgId).stream().map(Connection::view).toList();
    }

    private static void putIfNotNull(Map<String, String> map, String key, String value) {
        if (value != null && !value.isBlank()) {
            map.put(key, value);
        }
    }
}
