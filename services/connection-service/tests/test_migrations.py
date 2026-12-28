import asyncio
from uuid import uuid4

from sqlalchemy import text
from sqlalchemy.engine import make_url

from conftest import ROOT, run_migrations
from connection.database import create_engine

COLUMNS = text("""
    select table_name, column_name, data_type, character_maximum_length, is_nullable
    from information_schema.columns
    where table_schema = 'connection' and table_name in ('connection', 'oauth_state')
    order by table_name, ordinal_position
""")


async def _execute(url, *statements, autocommit=False):
    engine = create_engine(url)
    if autocommit:
        engine = engine.execution_options(isolation_level="AUTOCOMMIT")
    async with engine.begin() as c:
        for s in statements:
            result = await c.execute(text(s) if isinstance(s, str) else s)
        rows = result.all() if result.returns_rows else None
    await engine.dispose()
    return rows


def test_migrates_database_created_by_java_backend(db_url):
    """DB mà Flyway đã tạo bảng và có dữ liệu: migrate không lỗi, không mất dữ liệu, chạy lại được."""
    name = f"flyway_{uuid4().hex[:8]}"
    asyncio.run(_execute(db_url, f"create database {name}", autocommit=True))
    url = make_url(db_url).set(database=name).render_as_string(hide_password=False)
    v1 = ROOT.parents[1] / "backend/src/main/resources/db/migration/connection/V1__init.sql"
    ddl = [s for s in v1.read_text("utf-8").split(";") if s.strip()]
    org = uuid4()
    asyncio.run(
        _execute(
            url,
            "create schema connection",
            "set search_path to connection",
            *ddl,
            f"insert into connection values ('{uuid4()}', '{org}', 'GITHUB', 'CONNECTED', null, null, null,"
            f" 'ref', '{uuid4()}', now(), now())",
        )
    )
    run_migrations(url)
    run_migrations(url)
    assert asyncio.run(_execute(url, "select org_id from connection.connection")) == [(org,)]
    # Bảng do Alembic tạo từ đầu giống hệt bảng do Flyway tạo.
    assert asyncio.run(_execute(url, COLUMNS)) == asyncio.run(_execute(db_url, COLUMNS))
