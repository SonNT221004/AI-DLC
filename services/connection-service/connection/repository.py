"""Truy vấn DB. Transaction do service quản lý."""

from datetime import datetime
from uuid import UUID, uuid4

from sqlalchemy import delete, select
from sqlalchemy.dialects.postgresql import insert
from sqlalchemy.ext.asyncio import AsyncSession

from connection.models import Connection, OAuthState
from connection.schemas import ConnectionProvider, ConnectionStatus


class ConnectionRepository:
    def __init__(self, session: AsyncSession):
        self._session = session

    async def find_for_update(self, org_id: UUID, provider: ConnectionProvider) -> Connection | None:
        return await self._session.scalar(
            select(Connection)
            .where(Connection.org_id == org_id, Connection.provider == provider)
            .with_for_update()
        )

    async def find_by_org(self, org_id: UUID) -> list[Connection]:
        query = select(Connection).where(Connection.org_id == org_id).order_by(Connection.provider)
        return list(await self._session.scalars(query))

    async def upsert_connected(
        self,
        *,
        org_id: UUID,
        provider: ConnectionProvider,
        secret_ref: str,
        external_account: str | None,
        site_url: str | None,
        scopes: str | None,
        connected_by: UUID,
        now: datetime,
    ) -> Connection:
        """Mỗi org một kết nối cho mỗi provider; kết nối lại giữ nguyên id và created_at."""
        changes = {
            "status": ConnectionStatus.CONNECTED,
            "external_account": external_account,
            "site_url": site_url,
            "scopes": scopes,
            "connected_by": connected_by,
            "updated_at": now,
        }
        return (
            await self._session.scalars(
                insert(Connection)
                .values(
                    id=uuid4(),
                    org_id=org_id,
                    provider=provider,
                    secret_ref=secret_ref,
                    created_at=now,
                    **changes,
                )
                .on_conflict_do_update(index_elements=["org_id", "provider"], set_=changes)
                .returning(Connection)
            )
        ).one()

    async def delete(self, connection: Connection) -> None:
        await self._session.delete(connection)


class OAuthStateRepository:
    def __init__(self, session: AsyncSession):
        self._session = session

    def add(self, state: OAuthState) -> None:
        self._session.add(state)

    async def consume(self, state: str) -> OAuthState | None:
        """Lấy và xóa trong một câu lệnh: hai callback đồng thời chỉ một bên nhận được."""
        return await self._session.scalar(
            delete(OAuthState).where(OAuthState.state == state).returning(OAuthState)
        )

    async def delete_expired(self, now: datetime) -> None:
        await self._session.execute(delete(OAuthState).where(OAuthState.expires_at < now))
