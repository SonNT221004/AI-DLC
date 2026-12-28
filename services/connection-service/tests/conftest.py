"""Postgres thật (Testcontainers) dùng chung; mỗi test tự tạo org nên không cần dọn dữ liệu."""

import time
from collections.abc import AsyncIterator, Callable, Iterator
from dataclasses import dataclass, field
from datetime import UTC, datetime, timedelta
from pathlib import Path
from urllib.parse import parse_qsl, urlsplit
from uuid import UUID, uuid4

import httpx
import jwt
import pytest
from alembic import command
from alembic.config import Config
from cryptography.hazmat.primitives import serialization
from cryptography.hazmat.primitives.asymmetric import rsa
from fastapi import FastAPI
from testcontainers.community.postgres import PostgresContainer

from connection.config import Settings
from connection.main import create_app

ROOT = Path(__file__).parent.parent
KEY = rsa.generate_private_key(public_exponent=65537, key_size=2048)
PUBLIC_PEM = (
    KEY.public_key()
    .public_bytes(serialization.Encoding.PEM, serialization.PublicFormat.SubjectPublicKeyInfo)
    .decode()
)


class FakeClock:
    def __init__(self) -> None:
        self.now = datetime.now(UTC)

    def __call__(self) -> datetime:
        return self.now

    def advance(self, delta: timedelta) -> None:
        self.now += delta


@dataclass
class Session:
    """User đã đăng nhập trong một org."""

    role: str = "ADMIN"
    org_id: UUID = field(default_factory=uuid4)
    user_id: UUID = field(default_factory=uuid4)

    def token(self, key: rsa.RSAPrivateKey = KEY, headers: dict | None = None, **claims) -> str:
        payload = {
            "iss": "aidlc",
            "sub": str(self.user_id),
            "org": str(self.org_id),
            "role": self.role,
            "exp": int(time.time()) + 3600,
        } | claims
        return jwt.encode({k: v for k, v in payload.items() if v is not None}, key, "RS256", headers)

    @property
    def auth(self) -> dict[str, str]:
        return {"Authorization": f"Bearer {self.token()}"}

    def url(self, suffix: str = "") -> str:
        return f"/api/orgs/{self.org_id}/connections{suffix}"


def run_migrations(db_url: str) -> None:
    with pytest.MonkeyPatch.context() as mp:
        mp.setenv("CONNECTION_DB_URL", db_url)
        command.upgrade(Config(ROOT / "alembic.ini"), "head")


@pytest.fixture(scope="session")
def postgres() -> Iterator[PostgresContainer]:
    with PostgresContainer("postgres:16-alpine", driver="asyncpg") as container:
        yield container


@pytest.fixture(scope="session")
def db_url(postgres: PostgresContainer) -> str:
    url = postgres.get_connection_url()
    run_migrations(url)
    return url


@pytest.fixture
def clock() -> FakeClock:
    return FakeClock()


@pytest.fixture
async def app(db_url: str, clock: FakeClock) -> AsyncIterator[FastAPI]:
    settings = Settings(db_url=db_url, jwt_public_key=PUBLIC_PEM, secrets_backend="memory", mode="fake")
    app = create_app(settings, clock)
    async with app.router.lifespan_context(app):
        yield app


@pytest.fixture
async def client(app: FastAPI) -> AsyncIterator[httpx.AsyncClient]:
    transport = httpx.ASGITransport(app, raise_app_exceptions=False)
    async with httpx.AsyncClient(transport=transport, base_url="http://localhost:8080") as c:
        yield c


async def authorize(client: httpx.AsyncClient, s: Session, provider: str) -> dict[str, str]:
    """authorize → trang đồng ý fake; trả query của callback."""
    res = await client.post(s.url(f"/{provider}/authorize"), headers=s.auth)
    assert res.status_code == 200, res.text
    consent = await client.get(res.json()["authorizationUrl"])
    assert consent.status_code == 302, consent.text
    return dict(parse_qsl(urlsplit(consent.headers["location"]).query))


async def connect(client: httpx.AsyncClient, s: Session, provider: str) -> dict:
    query = await authorize(client, s, provider)
    res = await client.get("/api/connections/oauth/callback", params=query)
    assert res.status_code == 200, res.text
    return res.json()
