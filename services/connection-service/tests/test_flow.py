import asyncio
from datetime import datetime, timedelta

import pytest
from sqlalchemy import text

from conftest import Session, authorize, connect

CALLBACK = "/api/connections/oauth/callback"


async def state_count(app, state: str) -> int:
    async with app.state.engine.connect() as c:
        return await c.scalar(
            text("select count(*) from connection.oauth_state where state = :s"), {"s": state}
        )


async def test_token_goes_to_secret_store_and_only_ref_to_db(app, client, clock):
    admin = Session()
    view = await connect(client, admin, "ATLASSIAN")

    path = f"orgs/{admin.org_id}/connections/atlassian"
    assert view.keys() == {
        "id", "orgId", "provider", "status", "externalAccount", "siteUrl",
        "scopes", "secretRef", "connectedBy", "updatedAt",
    }  # fmt: skip
    assert (view["provider"], view["status"]) == ("ATLASSIAN", "CONNECTED")
    assert view["secretRef"] == path
    assert view["orgId"] == str(admin.org_id)
    assert view["connectedBy"] == str(admin.user_id)
    assert view["updatedAt"].endswith("Z")
    assert datetime.fromisoformat(view["updatedAt"]) == clock.now
    assert "fake-atlassian-token" not in str(view)

    secret = await app.state.secret_store.get(path)
    expires_at = secret.pop("expires_at")
    assert expires_at.endswith("Z")
    assert datetime.fromisoformat(expires_at) == clock.now + timedelta(hours=1)
    assert secret == {
        "access_token": "fake-atlassian-token",
        "refresh_token": "fake-atlassian-refresh",
        "scope": view["scopes"],
        "account": "fake-site",
        "site_url": "https://fake-site.atlassian.local",
        "cloud_id": "fake-cloud-id",
        "mode": "fake",
    }
    async with app.state.engine.connect() as c:
        row = (
            await c.execute(
                text("select c::text from connection.connection c where org_id = :o"), {"o": admin.org_id}
            )
        ).scalar_one()
    assert "fake-atlassian-token" not in row and "fake-atlassian-refresh" not in row

    assert (await client.delete(admin.url("/ATLASSIAN"), headers=admin.auth)).status_code == 204
    assert await app.state.secret_store.get(path) is None
    assert (await client.get(admin.url(), headers=admin.auth)).json() == []
    again = await client.delete(admin.url("/ATLASSIAN"), headers=admin.auth)
    assert (again.status_code, again.json()["detail"]) == (404, "not connected")


async def test_blank_values_are_not_stored_in_secret(app, client):
    admin = Session()
    view = await connect(client, admin, "GITHUB")
    assert view["scopes"] == ""
    secret = await app.state.secret_store.get(view["secretRef"])
    assert "scope" not in secret and "cloud_id" not in secret


async def test_list_is_sorted_and_scoped_to_org(client):
    admin = Session()
    await connect(client, admin, "GITHUB")
    await connect(client, admin, "ATLASSIAN")
    await connect(client, Session(), "GITHUB")
    res = await client.get(admin.url(), headers=admin.auth)
    assert [c["provider"] for c in res.json()] == ["ATLASSIAN", "GITHUB"]


async def test_reconnect_updates_the_same_connection(client, clock):
    admin = Session()
    first = await connect(client, admin, "GITHUB")
    clock.advance(timedelta(minutes=1))
    other_admin = Session(org_id=admin.org_id)
    second = await connect(client, other_admin, "GITHUB")
    assert second["id"] == first["id"]
    assert second["connectedBy"] == str(other_admin.user_id)
    assert second["updatedAt"] > first["updatedAt"]


async def test_state_is_single_use(client):
    query = await authorize(client, Session(), "GITHUB")
    assert (await client.get(CALLBACK, params=query)).status_code == 200
    res = await client.get(CALLBACK, params=query)
    assert (res.status_code, res.json()["detail"]) == (400, "unknown or used state")


async def test_concurrent_callbacks_only_one_wins(client):
    query = await authorize(client, Session(), "GITHUB")
    results = await asyncio.gather(*(client.get(CALLBACK, params=query) for _ in range(5)))
    assert sorted(r.status_code for r in results) == [200, 400, 400, 400, 400]


async def test_expired_state(client, clock):
    query = await authorize(client, Session(), "GITHUB")
    clock.advance(timedelta(minutes=10, seconds=1))
    res = await client.get(CALLBACK, params=query)
    assert (res.status_code, res.json()["detail"]) == (400, "authorization expired; start again")


@pytest.mark.parametrize(
    ("params", "detail"),
    [
        ({"error": "access_denied"}, "provider denied authorization: access_denied"),
        ({}, "missing code"),
        ({"code": "bogus"}, "invalid fake authorization code"),
    ],
)
async def test_failed_callback_still_consumes_state(app, client, params, detail):
    state = (await authorize(client, Session(), "GITHUB"))["state"]
    res = await client.get(CALLBACK, params={"state": state} | params)
    assert (res.status_code, res.json()["detail"]) == (400, detail)
    assert await state_count(app, state) == 0


@pytest.mark.parametrize(
    ("params", "detail"),
    [
        ({"code": "x"}, "missing state"),
        ({"code": "x", "state": ""}, "missing state"),
        ({"code": "x", "state": "nope"}, "unknown or used state"),
        ({"error": "access_denied", "state": "nope"}, "unknown or used state"),
    ],
)
async def test_bad_state(client, params, detail):
    res = await client.get(CALLBACK, params=params)
    assert (res.status_code, res.json()["detail"]) == (400, detail)


async def test_failed_secret_write_leaves_no_connection(app, client, monkeypatch):
    async def fail(*_):
        raise RuntimeError("vault down: s3cret")

    admin = Session()
    query = await authorize(client, admin, "GITHUB")
    monkeypatch.setattr(app.state.secret_store, "put", fail)
    res = await client.get(CALLBACK, params=query)
    assert (res.status_code, res.json()["detail"]) == (500, "internal error")
    assert (await client.get(admin.url(), headers=admin.auth)).json() == []


async def test_purge_removes_only_expired_states(app, client, clock):
    old = (await authorize(client, Session(), "GITHUB"))["state"]
    clock.advance(timedelta(minutes=11))
    fresh = (await authorize(client, Session(), "GITHUB"))["state"]
    await app.state.service.purge_expired_states()
    assert await state_count(app, old) == 0
    assert await state_count(app, fresh) == 1


async def test_fake_authorize_rejects_foreign_redirect(client):
    res = await client.get(
        "/api/connections/oauth/fake/authorize",
        params={"state": "s", "redirect_uri": "https://evil.example/cb"},
    )
    assert res.status_code == 400


async def test_health(client):
    res = await client.get("/health")
    assert (res.status_code, res.json()) == (200, {"status": "UP"})
