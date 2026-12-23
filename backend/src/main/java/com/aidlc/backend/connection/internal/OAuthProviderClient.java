package com.aidlc.backend.connection.internal;

import com.aidlc.contracts.connection.ConnectionProvider;

/** Một nhà cung cấp OAuth 2.0 (authorization code flow). */
interface OAuthProviderClient {

    ConnectionProvider provider();

    /** URL trình duyệt của người dùng được chuyển tới để đồng ý cấp quyền. */
    String authorizationUrl(String state, String redirectUri);

    /** Đổi code lấy token, kèm thông tin tài khoản/site. */
    OAuthGrant exchange(String code, String redirectUri);

    /** {@code real} hoặc {@code fake}; lưu cùng token để worker chọn client tương ứng. */
    String mode();
}
