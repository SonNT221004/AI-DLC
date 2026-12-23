-- Module Connection. Token không nằm ở đây: chỉ giữ secret_ref (path trong SecretStore).
-- org_id / connected_by tham chiếu module User / Org nhưng không có foreign key chéo schema.

CREATE TABLE connection (
    id               uuid PRIMARY KEY,
    org_id           uuid         NOT NULL,
    provider         varchar(20)  NOT NULL CHECK (provider IN ('ATLASSIAN', 'GITHUB')),
    status           varchar(20)  NOT NULL CHECK (status IN ('CONNECTED', 'ERROR')),
    external_account varchar(200),
    site_url         varchar(500),
    scopes           varchar(1000),
    secret_ref       varchar(300) NOT NULL,
    connected_by     uuid         NOT NULL,
    created_at       timestamptz  NOT NULL,
    updated_at       timestamptz  NOT NULL,
    UNIQUE (org_id, provider)
);

-- state của luồng OAuth authorization code: dùng một lần, hết hạn sau vài phút.
CREATE TABLE oauth_state (
    state        varchar(100) PRIMARY KEY,
    org_id       uuid         NOT NULL,
    provider     varchar(20)  NOT NULL,
    user_id      uuid         NOT NULL,
    redirect_uri varchar(500) NOT NULL,
    expires_at   timestamptz  NOT NULL
);

CREATE INDEX oauth_state_expires_idx ON oauth_state (expires_at);
