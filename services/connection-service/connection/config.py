"""Cấu hình đọc từ biến môi trường, cùng tên với backend Java. Biến rỗng coi như không đặt."""

from datetime import timedelta
from typing import Annotated, Literal

from pydantic import AfterValidator, AliasChoices, Field, SecretStr
from pydantic_settings import BaseSettings, SettingsConfigDict

CALLBACK_PATH = "/api/connections/oauth/callback"

BaseUrl = Annotated[str, AfterValidator(lambda v: v.rstrip("/"))]


def _env(*names: str) -> AliasChoices:
    """Tên biến theo thứ tự ưu tiên."""
    return AliasChoices(*names)


class Settings(BaseSettings):
    model_config = SettingsConfigDict(env_ignore_empty=True, populate_by_name=True, extra="ignore")

    host: str = Field("0.0.0.0", validation_alias=_env("CONNECTION_HOST"))
    port: int = Field(8083, validation_alias=_env("CONNECTION_PORT"))
    db_url: str = Field(
        "postgresql+asyncpg://aidlc:aidlc@localhost:5432/aidlc",
        validation_alias=_env("CONNECTION_DB_URL"),
        repr=False,
    )
    purge_enabled: bool = Field(True, validation_alias=_env("AIDLC_SCHEDULING_ENABLED"))

    # JWT do backend phát. Có PEM thì dùng PEM, không thì lấy key qua JWKS.
    jwks_uri: str = Field(
        "http://localhost:8081/api/auth/jwks.json", validation_alias=_env("AIDLC_JWKS_URI")
    )
    jwt_public_key: str | None = Field(None, validation_alias=_env("AIDLC_JWT_PUBLIC_KEY"))

    # fake: provider giả, chạy local không cần tài khoản; real: Atlassian + GitHub App thật.
    mode: Literal["fake", "real"] = Field(
        "fake", validation_alias=_env("AIDLC_CONNECTIONS_MODE", "AIDLC_INTEGRATIONS_MODE")
    )
    # URL công khai mà trình duyệt gọi tới, dùng để dựng redirect URI.
    public_base_url: BaseUrl = Field(
        "http://localhost:8080", validation_alias=_env("AIDLC_CONNECTIONS_PUBLIC_BASE_URL")
    )
    state_ttl: timedelta = Field(
        timedelta(minutes=10), validation_alias=_env("AIDLC_CONNECTIONS_STATE_TTL")
    )

    atlassian_client_id: str | None = Field(None, validation_alias=_env("ATLASSIAN_CLIENT_ID"))
    atlassian_client_secret: SecretStr | None = Field(
        None, validation_alias=_env("ATLASSIAN_CLIENT_SECRET")
    )
    # Quyền tối thiểu: đọc/ghi trang Confluence, đọc/ghi issue Jira, refresh token.
    atlassian_scopes: str = Field(
        "read:confluence-content.all write:confluence-content read:confluence-space.summary "
        "read:jira-work write:jira-work offline_access",
        validation_alias=_env("AIDLC_CONNECTIONS_ATLASSIAN_SCOPES"),
    )
    atlassian_auth_base_url: BaseUrl = Field(
        "https://auth.atlassian.com", validation_alias=_env("AIDLC_CONNECTIONS_ATLASSIAN_AUTH_BASE_URL")
    )
    atlassian_api_base_url: BaseUrl = Field(
        "https://api.atlassian.com", validation_alias=_env("AIDLC_CONNECTIONS_ATLASSIAN_API_BASE_URL")
    )

    # GitHub App: quyền đặt trong cấu hình app, không có scope trong URL authorize.
    github_client_id: str | None = Field(None, validation_alias=_env("GITHUB_APP_CLIENT_ID"))
    github_client_secret: SecretStr | None = Field(
        None, validation_alias=_env("GITHUB_APP_CLIENT_SECRET")
    )
    github_base_url: BaseUrl = Field(
        "https://github.com", validation_alias=_env("AIDLC_CONNECTIONS_GITHUB_BASE_URL")
    )
    github_api_base_url: BaseUrl = Field(
        "https://api.github.com", validation_alias=_env("AIDLC_CONNECTIONS_GITHUB_API_BASE_URL")
    )

    secrets_backend: Literal["vault", "local", "memory"] = Field(
        "local", validation_alias=_env("AIDLC_SECRETS_BACKEND")
    )
    vault_uri: BaseUrl = Field(
        "http://localhost:8200", validation_alias=_env("AIDLC_SECRETS_VAULT_URI", "VAULT_URI")
    )
    vault_token: SecretStr | None = Field(
        None, validation_alias=_env("AIDLC_SECRETS_VAULT_TOKEN", "VAULT_TOKEN")
    )
    vault_mount: str = Field("secret", validation_alias=_env("AIDLC_SECRETS_VAULT_MOUNT"))
    vault_prefix: str = Field("aidlc", validation_alias=_env("AIDLC_SECRETS_VAULT_PREFIX"))
    secrets_directory: str = Field(
        ".secrets", validation_alias=_env("AIDLC_SECRETS_LOCAL_DIRECTORY")
    )
    secrets_key: SecretStr | None = Field(None, validation_alias=_env("AIDLC_SECRETS_LOCAL_KEY"))

    @property
    def callback_url(self) -> str:
        return self.public_base_url + CALLBACK_PATH
