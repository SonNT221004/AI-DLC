import secrets
from datetime import UTC, datetime
from uuid import UUID

from connection import secret_store as keys
from connection.config import Settings
from connection.database import SessionFactory
from connection.errors import ApiError
from connection.models import OAuthState
from connection.oauth import Clock, OAuthClients, OAuthGrant
from connection.repository import ConnectionRepository, OAuthStateRepository
from connection.schemas import AuthorizationView, ConnectionProvider, ConnectionView
from connection.secret_store import SecretStore, connection_path


class ConnectionService:
    def __init__(
        self,
        sessions: SessionFactory,
        clients: OAuthClients,
        secret_store: SecretStore,
        settings: Settings,
        clock: Clock,
    ):
        self._sessions = sessions
        self._clients = clients
        self._secrets = secret_store
        self._settings = settings
        self._clock = clock

    async def list(self, org_id: UUID) -> list[ConnectionView]:
        async with self._sessions() as session:
            rows = await ConnectionRepository(session).find_by_org(org_id)
        return [ConnectionView.model_validate(c) for c in rows]

    async def start_authorization(
        self, org_id: UUID, provider: ConnectionProvider, user_id: UUID
    ) -> AuthorizationView:
        """Bước 1: tạo state dùng một lần, trả URL trang đồng ý của provider."""
        state = secrets.token_urlsafe(32)
        expires_at = self._clock() + self._settings.state_ttl
        redirect_uri = self._settings.callback_url
        async with self._sessions.begin() as session:
            OAuthStateRepository(session).add(
                OAuthState(
                    state=state,
                    org_id=org_id,
                    provider=provider,
                    user_id=user_id,
                    redirect_uri=redirect_uri,
                    expires_at=expires_at,
                )
            )
        url = self._clients[provider].authorization_url(state, redirect_uri)
        return AuthorizationView(authorization_url=url, state=state, expires_at=expires_at)

    async def complete(self, state: str | None, code: str | None, error: str | None) -> ConnectionView:
        """Bước 2 (callback): đổi code lấy token, lưu token vào SecretStore, DB chỉ giữ path."""
        if _blank(state):
            raise ApiError.bad_request("missing state")
        # Commit ngay: state mất hiệu lực dù bước sau lỗi, và không giữ kết nối DB khi gọi provider.
        async with self._sessions.begin() as session:
            s = await OAuthStateRepository(session).consume(state)
        if s is None:
            raise ApiError.bad_request("unknown or used state")
        if s.expires_at < self._clock():
            raise ApiError.bad_request("authorization expired; start again")
        if not _blank(error):
            raise ApiError.bad_request(f"provider denied authorization: {error}")
        if _blank(code):
            raise ApiError.bad_request("missing code")

        client = self._clients[s.provider]
        grant = await client.exchange(code, s.redirect_uri)
        path = connection_path(s.org_id, s.provider)
        async with self._sessions.begin() as session:
            # Ghi DB trước để khóa dòng: disconnect đồng thời không xóa mất token vừa lưu.
            # Lưu token lỗi thì rollback, không để lại kết nối thiếu token.
            row = await ConnectionRepository(session).upsert_connected(
                org_id=s.org_id,
                provider=s.provider,
                secret_ref=path,
                external_account=grant.external_account,
                site_url=grant.site_url,
                scopes=grant.scope,
                connected_by=s.user_id,
                now=self._clock(),
            )
            await self._secrets.put(path, _secret_data(grant, client.mode))
        return ConnectionView.model_validate(row)

    async def disconnect(self, org_id: UUID, provider: ConnectionProvider) -> None:
        async with self._sessions.begin() as session:
            repository = ConnectionRepository(session)
            row = await repository.find_for_update(org_id, provider)
            if row is None:
                raise ApiError.not_found("not connected")
            await self._secrets.delete(row.secret_ref)
            await repository.delete(row)

    async def purge_expired_states(self) -> None:
        async with self._sessions.begin() as session:
            await OAuthStateRepository(session).delete_expired(self._clock())


def _blank(value: str | None) -> bool:
    return value is None or not value.strip()


def _secret_data(grant: OAuthGrant, mode: str) -> dict[str, str]:
    data = {
        **grant.extra,
        keys.ACCESS_TOKEN: grant.access_token,
        keys.REFRESH_TOKEN: grant.refresh_token,
        keys.EXPIRES_AT: _iso(grant.expires_at) if grant.expires_at else None,
        keys.SCOPE: grant.scope,
        keys.ACCOUNT: grant.external_account,
        keys.SITE_URL: grant.site_url,
        keys.MODE: mode,
    }
    return {k: v for k, v in data.items() if not _blank(v)}


def _iso(value: datetime) -> str:
    """ISO-8601 đuôi Z, cùng dạng với Instant.toString() của Java."""
    return value.astimezone(UTC).isoformat().replace("+00:00", "Z")
