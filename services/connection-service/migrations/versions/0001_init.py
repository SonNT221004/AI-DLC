"""Bảng connection và oauth_state.

Cùng DDL với backend/src/main/resources/db/migration/connection/V1__init.sql. IF NOT EXISTS để chạy
được trên database mà Flyway của backend Java đã tạo sẵn bảng.
"""

from alembic import op

revision = "0001"
down_revision = None


def upgrade() -> None:
    # Token không nằm ở đây: chỉ giữ secret_ref (path trong SecretStore).
    # org_id / connected_by tham chiếu module User / Org nhưng không có foreign key chéo schema.
    op.execute("""
        CREATE TABLE IF NOT EXISTS connection.connection (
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
        )
    """)
    op.execute("""
        CREATE TABLE IF NOT EXISTS connection.oauth_state (
            state        varchar(100) PRIMARY KEY,
            org_id       uuid         NOT NULL,
            provider     varchar(20)  NOT NULL,
            user_id      uuid         NOT NULL,
            redirect_uri varchar(500) NOT NULL,
            expires_at   timestamptz  NOT NULL
        )
    """)
    op.execute("CREATE INDEX IF NOT EXISTS oauth_state_expires_idx ON connection.oauth_state (expires_at)")


def downgrade() -> None:
    raise NotImplementedError("bảng có thể do backend Java tạo và đang dùng; không xóa tự động")
