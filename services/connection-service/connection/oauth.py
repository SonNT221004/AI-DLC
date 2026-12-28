"""Client OAuth 2.0 (authorization code flow) cho từng provider."""

import logging
from collections.abc import Callable, Mapping
from dataclasses import dataclass, field
from datetime import UTC, datetime, timedelta
from typing import Any, Protocol
from urllib.parse import quote, urlencode

import httpx
from pydantic import SecretStr

from connection.config import Settings
from connection.errors import ApiError
from connection.schemas import ConnectionProvider
from connection.secret_store import CLOUD_ID

log = logging.getLogger(__name__)

type Clock = Callable[[], datetime]

FAKE_AUTHORIZE_PATH = "/api/connections/oauth/fake/authorize"
FAKE_CODE_PREFIX = "fake-code-"


def utc_now() -> datetime:
    return datetime.now(UTC)


def with_query(url: str, params: Mapping[str, str]) -> str:
    return f"{url}?{urlencode(params, quote_via=quote)}"


@dataclass(frozen=True)
class OAuthGrant:
    """Kết quả đổi code lấy token. ``expires_at`` None = token không hết hạn."""

    access_token: str = field(repr=False)
    refresh_token: str | None = field(repr=False)
    expires_at: datetime | None
    scope: str | None
    external_account: str | None
    site_url: str | None
    extra: Mapping[str, str] = field(default_factory=dict)


class OAuthProviderClient(Protocol):
    mode: str
    """``real`` hoặc ``fake``; lưu cùng token để worker chọn client tương ứng."""

    def authorization_url(self, state: str, redirect_uri: str) -> str: ...

    async def exchange(self, code: str, redirect_uri: str) -> OAuthGrant: ...


type OAuthClients = Mapping[ConnectionProvider, OAuthProviderClient]


async def _call(system: str, http: httpx.AsyncClient, method: str, url: str, **kwargs: Any) -> Any:
    """Trả JSON; mọi lỗi → 502. Không đưa body của provider vào thông báo vì có thể chứa token."""
    try:
        res = await http.request(method, url, **kwargs)
        res.raise_for_status()
        return res.json()
    except httpx.HTTPStatusError as e:
        reason = f"HTTP {e.response.status_code}"
    except httpx.HTTPError as e:
        reason = type(e).__name__
    except ValueError:
        reason = "invalid JSON"
    raise ApiError.bad_gateway(f"{system} token exchange failed: {reason}")


def _access_token(system: str, token: Any) -> str:
    value = token.get("access_token") if isinstance(token, dict) else None
    if not value:
        raise ApiError.bad_gateway(f"{system} token exchange failed: no access token")
    return value


def _require_credentials(
    name: str, client_id: str | None, client_secret: SecretStr | None
) -> tuple[str, str]:
    secret = client_secret.get_secret_value() if client_secret else ""
    if not client_id or not client_id.strip() or not secret.strip():
        raise ValueError(f"{name}_CLIENT_ID/{name}_CLIENT_SECRET are required in real mode")
    return client_id, secret


class AtlassianOAuthClient:
    """OAuth 2.0 (3LO): một token dùng cho cả Confluence và Jira của site được cấp quyền."""

    mode = "real"

    def __init__(self, settings: Settings, http: httpx.AsyncClient, clock: Clock):
        self._client_id, self._client_secret = _require_credentials(
            "ATLASSIAN", settings.atlassian_client_id, settings.atlassian_client_secret
        )
        self._scopes = settings.atlassian_scopes
        self._auth_url = settings.atlassian_auth_base_url
        self._api_url = settings.atlassian_api_base_url
        self._http = http
        self._clock = clock

    def authorization_url(self, state: str, redirect_uri: str) -> str:
        return with_query(
            f"{self._auth_url}/authorize",
            {
                "audience": "api.atlassian.com",
                "client_id": self._client_id,
                "scope": self._scopes,
                "redirect_uri": redirect_uri,
                "state": state,
                "response_type": "code",
                "prompt": "consent",
            },
        )

    async def exchange(self, code: str, redirect_uri: str) -> OAuthGrant:
        token = await _call(
            "Atlassian",
            self._http,
            "POST",
            f"{self._auth_url}/oauth/token",
            json={
                "grant_type": "authorization_code",
                "client_id": self._client_id,
                "client_secret": self._client_secret,
                "code": code,
                "redirect_uri": redirect_uri,
            },
        )
        access_token = _access_token("Atlassian", token)
        sites = await _call(
            "Atlassian",
            self._http,
            "GET",
            f"{self._api_url}/oauth/token/accessible-resources",
            headers={"Authorization": f"Bearer {access_token}", "Accept": "application/json"},
        )
        if not isinstance(sites, list) or not sites:
            raise ApiError.bad_gateway("Atlassian token grants access to no site")
        site = sites[0]
        return OAuthGrant(
            access_token=access_token,
            refresh_token=token.get("refresh_token"),
            expires_at=self._clock() + timedelta(seconds=int(token.get("expires_in") or 3600)),
            scope=token.get("scope"),
            external_account=site.get("name"),
            site_url=site.get("url"),
            extra={CLOUD_ID: site.get("id") or ""},
        )


class GitHubAppOAuthClient:
    """GitHub App, user access token. Quyền do cấu hình app quyết định và chỉ áp dụng trên repo
    đã cài app. Hệ thống không bao giờ gọi API merge."""

    mode = "real"

    def __init__(self, settings: Settings, http: httpx.AsyncClient, clock: Clock):
        self._client_id, self._client_secret = _require_credentials(
            "GITHUB_APP", settings.github_client_id, settings.github_client_secret
        )
        self._base_url = settings.github_base_url
        self._api_url = settings.github_api_base_url
        self._http = http
        self._clock = clock

    def authorization_url(self, state: str, redirect_uri: str) -> str:
        return with_query(
            f"{self._base_url}/login/oauth/authorize",
            {"client_id": self._client_id, "redirect_uri": redirect_uri, "state": state},
        )

    async def exchange(self, code: str, redirect_uri: str) -> OAuthGrant:
        token = await _call(
            "GitHub",
            self._http,
            "POST",
            f"{self._base_url}/login/oauth/access_token",
            headers={"Accept": "application/json"},
            json={
                "client_id": self._client_id,
                "client_secret": self._client_secret,
                "code": code,
                "redirect_uri": redirect_uri,
            },
        )
        # GitHub trả lỗi với HTTP 200 + trường error.
        if isinstance(token, dict) and token.get("error"):
            reason = token.get("error_description") or token["error"]
            raise ApiError.bad_gateway(f"GitHub token exchange failed: {reason}")
        access_token = _access_token("GitHub", token)
        user = await _call(
            "GitHub",
            self._http,
            "GET",
            f"{self._api_url}/user",
            headers={
                "Authorization": f"Bearer {access_token}",
                "Accept": "application/vnd.github+json",
            },
        )
        expires_in = token.get("expires_in")
        return OAuthGrant(
            access_token=access_token,
            refresh_token=token.get("refresh_token"),
            expires_at=None if expires_in is None else self._clock() + timedelta(seconds=int(expires_in)),
            scope=token.get("scope") or "",
            external_account=user.get("login") if isinstance(user, dict) else None,
            site_url=self._base_url,
        )


class FakeOAuthClient:
    """Provider giả cho local / test: "trang đồng ý" là endpoint của chính service này."""

    mode = "fake"

    def __init__(self, provider: ConnectionProvider, public_base_url: str, clock: Clock):
        self._provider = provider
        self._public_base_url = public_base_url
        self._clock = clock

    def authorization_url(self, state: str, redirect_uri: str) -> str:
        return with_query(
            self._public_base_url + FAKE_AUTHORIZE_PATH,
            {"provider": self._provider.value, "state": state, "redirect_uri": redirect_uri},
        )

    async def exchange(self, code: str, redirect_uri: str) -> OAuthGrant:
        if not code.startswith(FAKE_CODE_PREFIX):
            raise ApiError.bad_request("invalid fake authorization code")
        match self._provider:
            case ConnectionProvider.ATLASSIAN:
                return OAuthGrant(
                    access_token="fake-atlassian-token",
                    refresh_token="fake-atlassian-refresh",
                    expires_at=self._clock() + timedelta(hours=1),
                    scope="read:confluence-content.all write:confluence-content "
                    "read:jira-work write:jira-work offline_access",
                    external_account="fake-site",
                    site_url="https://fake-site.atlassian.local",
                    extra={CLOUD_ID: "fake-cloud-id"},
                )
            case ConnectionProvider.GITHUB:
                return OAuthGrant(
                    access_token="fake-github-token",
                    refresh_token="fake-github-refresh",
                    expires_at=self._clock() + timedelta(hours=8),
                    scope="",
                    external_account="fake-bot",
                    site_url="https://github.local",
                )


def create_oauth_clients(settings: Settings, http: httpx.AsyncClient, clock: Clock) -> OAuthClients:
    if settings.mode == "fake":
        log.warning("Connections run in FAKE mode: OAuth consent is simulated, tokens are fake")
        return {p: FakeOAuthClient(p, settings.public_base_url, clock) for p in ConnectionProvider}
    return {
        ConnectionProvider.ATLASSIAN: AtlassianOAuthClient(settings, http, clock),
        ConnectionProvider.GITHUB: GitHubAppOAuthClient(settings, http, clock),
    }
