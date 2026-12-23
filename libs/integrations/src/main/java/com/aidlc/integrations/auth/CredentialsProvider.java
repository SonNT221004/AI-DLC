package com.aidlc.integrations.auth;

import com.aidlc.contracts.connection.ConnectionProvider;

/** Lấy token còn hạn của org; tự refresh khi sắp hết hạn. */
public interface CredentialsProvider {

    /**
     * @throws com.aidlc.integrations.IntegrationException NOT_CONNECTED nếu org chưa kết nối,
     *         UNAUTHORIZED nếu token hết hạn và không refresh được
     */
    Credentials get(String orgId, ConnectionProvider provider);
}
