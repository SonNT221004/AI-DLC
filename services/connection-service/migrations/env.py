import asyncio

from alembic import context
from sqlalchemy import Connection, text

from connection.config import Settings
from connection.database import create_engine
from connection.models import SCHEMA, Base

LOCK_ID = 7_283_083  # nhiều instance khởi động cùng lúc: lần lượt migrate


def migrate(connection: Connection) -> None:
    with connection.begin():
        connection.execute(text("SELECT pg_advisory_xact_lock(:id)"), {"id": LOCK_ID})
        exists = connection.scalar(text("SELECT 1 FROM pg_namespace WHERE nspname = :s"), {"s": SCHEMA})
        if not exists:
            connection.execute(text(f"CREATE SCHEMA {SCHEMA}"))
        context.configure(
            connection=connection,
            target_metadata=Base.metadata,
            version_table_schema=SCHEMA,
        )
        with context.begin_transaction():
            context.run_migrations()


async def main() -> None:
    engine = create_engine(Settings().db_url)
    try:
        async with engine.connect() as connection:
            await connection.run_sync(migrate)
    finally:
        await engine.dispose()


if context.is_offline_mode():
    raise SystemExit("offline mode (--sql) is not supported")
asyncio.run(main())
