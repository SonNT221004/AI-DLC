"""Bảng trong schema ``connection``. DDL nằm ở ``migrations/``."""

from datetime import datetime
from uuid import UUID

from sqlalchemy import DateTime, Enum, String, UniqueConstraint
from sqlalchemy.orm import DeclarativeBase, Mapped, mapped_column

from connection.schemas import ConnectionProvider, ConnectionStatus

SCHEMA = "connection"


class Base(DeclarativeBase):
    type_annotation_map = {
        datetime: DateTime(timezone=True),
        # Lưu varchar như bản Java, không dùng kiểu enum của Postgres.
        ConnectionProvider: Enum(ConnectionProvider, native_enum=False, create_constraint=False, length=20),
        ConnectionStatus: Enum(ConnectionStatus, native_enum=False, create_constraint=False, length=20),
    }


class Connection(Base):
    __tablename__ = "connection"
    __table_args__ = (UniqueConstraint("org_id", "provider"), {"schema": SCHEMA})

    id: Mapped[UUID] = mapped_column(primary_key=True)
    org_id: Mapped[UUID]
    provider: Mapped[ConnectionProvider]
    status: Mapped[ConnectionStatus]
    external_account: Mapped[str | None] = mapped_column(String(200))
    site_url: Mapped[str | None] = mapped_column(String(500))
    scopes: Mapped[str | None] = mapped_column(String(1000))
    secret_ref: Mapped[str] = mapped_column(String(300))
    connected_by: Mapped[UUID]
    created_at: Mapped[datetime]
    updated_at: Mapped[datetime]


class OAuthState(Base):
    """``state`` của luồng authorization code: dùng một lần, hết hạn sau vài phút."""

    __tablename__ = "oauth_state"
    __table_args__ = {"schema": SCHEMA}

    state: Mapped[str] = mapped_column(String(100), primary_key=True)
    org_id: Mapped[UUID]
    provider: Mapped[ConnectionProvider]
    user_id: Mapped[UUID]
    redirect_uri: Mapped[str] = mapped_column(String(500))
    expires_at: Mapped[datetime]
