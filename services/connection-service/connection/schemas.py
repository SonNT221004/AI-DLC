"""Kiểu dữ liệu của API. JSON dùng camelCase như backend Java."""

from datetime import datetime
from enum import StrEnum
from uuid import UUID

from pydantic import BaseModel, ConfigDict
from pydantic.alias_generators import to_camel


class ConnectionProvider(StrEnum):
    """Confluence và Jira dùng chung một kết nối Atlassian."""

    ATLASSIAN = "ATLASSIAN"
    GITHUB = "GITHUB"


class ConnectionStatus(StrEnum):
    CONNECTED = "CONNECTED"
    ERROR = "ERROR"
    """Token không dùng được (refresh thất bại); cần kết nối lại."""


class ApiModel(BaseModel):
    model_config = ConfigDict(alias_generator=to_camel, populate_by_name=True, from_attributes=True)


class ConnectionView(ApiModel):
    """Thông tin kết nối, không có token. ``secret_ref`` là path trong SecretStore."""

    id: UUID
    org_id: UUID
    provider: ConnectionProvider
    status: ConnectionStatus
    external_account: str | None
    site_url: str | None
    scopes: str | None
    secret_ref: str
    connected_by: UUID
    updated_at: datetime


class AuthorizationView(ApiModel):
    authorization_url: str
    state: str
    expires_at: datetime
