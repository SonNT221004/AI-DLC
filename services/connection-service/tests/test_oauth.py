"""Client thật gọi vào HTTP giả lập (respx) thay cho Atlassian / GitHub."""

import json
from datetime import UTC, datetime
from urllib.parse import parse_qs, urlsplit

import httpx
import pytest

from connection.config import Settings
from connection.errors import ApiError
from connection.oauth import AtlassianOAuthClient, GitHubAppOAuthClient, create_oauth_clients

REDIRECT = "http://localhost:8080/api/connections/oauth/callback"
AUTH = "https://auth.atlassian.com"
API = "https://api.atlassian.com"
SETTINGS = Settings(
    mode="real",
    atlassian_client_id="cid",
    atlassian_client_secret="secret",
    atlassian_scopes="read:jira-work offline_access",
    github_client_id="gh-cid",
    github_client_secret="gh-secret",
)


def clock() -> datetime:
    return datetime(2026, 1, 1, tzinfo=UTC)


@pytest.fixture
async def http():
    async with httpx.AsyncClient() as c:
        yield c


@pytest.fixture
def atlassian(http):
    return AtlassianOAuthClient(SETTINGS, http, clock)


@pytest.fixture
def github(http):
    return GitHubAppOAuthClient(SETTINGS, http, clock)


def test_atlassian_authorization_url(atlassian):
    url = atlassian.authorization_url("st-1", REDIRECT)
    assert url.startswith(f"{AUTH}/authorize?")
    assert "+" not in url
    assert parse_qs(urlsplit(url).query) == {
        "audience": ["api.atlassian.com"],
        "client_id": ["cid"],
        "scope": ["read:jira-work offline_access"],
        "redirect_uri": [REDIRECT],
        "state": ["st-1"],
        "response_type": ["code"],
        "prompt": ["consent"],
    }


async def test_atlassian_exchange_reads_token_and_site(atlassian, respx_mock):
    token = respx_mock.post(f"{AUTH}/oauth/token").respond(
        json={"access_token": "at", "refresh_token": "rt", "expires_in": 3600, "scope": "read:jira-work"}
    )
    respx_mock.get(
        f"{API}/oauth/token/accessible-resources", headers={"Authorization": "Bearer at"}
    ).respond(json=[{"id": "cloud-1", "name": "acme", "url": "https://acme.atlassian.net"}])

    g = await atlassian.exchange("c-1", REDIRECT)
    assert json.loads(token.calls.last.request.content) == {
        "grant_type": "authorization_code",
        "client_id": "cid",
        "client_secret": "secret",
        "code": "c-1",
        "redirect_uri": REDIRECT,
    }
    assert (g.access_token, g.refresh_token, g.scope) == ("at", "rt", "read:jira-work")
    assert g.expires_at == datetime(2026, 1, 1, 1, tzinfo=UTC)
    assert (g.external_account, g.site_url) == ("acme", "https://acme.atlassian.net")
    assert g.extra == {"cloud_id": "cloud-1"}
    assert "'at'" not in repr(g) and "'rt'" not in repr(g)


async def test_atlassian_without_sites(atlassian, respx_mock):
    respx_mock.post(f"{AUTH}/oauth/token").respond(json={"access_token": "at"})
    respx_mock.get(f"{API}/oauth/token/accessible-resources").respond(json=[])
    with pytest.raises(ApiError, match="no site") as e:
        await atlassian.exchange("c", REDIRECT)
    assert e.value.status == 502


@pytest.mark.parametrize(
    ("response", "reason"),
    [
        ({"status_code": 401, "json": {"error": "leaky-body"}}, "HTTP 401"),
        ({"text": "<html>"}, "invalid JSON"),
        ({"json": {}}, "no access token"),
        ({"json": []}, "no access token"),
    ],
)
async def test_atlassian_errors_are_bad_gateway(atlassian, respx_mock, response, reason):
    respx_mock.post(f"{AUTH}/oauth/token").respond(**response)
    with pytest.raises(ApiError) as e:
        await atlassian.exchange("c", REDIRECT)
    assert (e.value.status, e.value.detail) == (502, f"Atlassian token exchange failed: {reason}")


async def test_timeout_is_bad_gateway(github, respx_mock):
    respx_mock.post("https://github.com/login/oauth/access_token").mock(side_effect=httpx.ReadTimeout)
    with pytest.raises(ApiError, match="ReadTimeout") as e:
        await github.exchange("c", REDIRECT)
    assert e.value.status == 502


@pytest.mark.parametrize(
    ("extra", "expires_at"),
    [({"expires_in": 28800}, datetime(2026, 1, 1, 8, tzinfo=UTC)), ({}, None)],
)
async def test_github_exchange_reads_token_and_login(github, respx_mock, extra, expires_at):
    respx_mock.post(
        "https://github.com/login/oauth/access_token", headers={"Accept": "application/json"}
    ).respond(json={"access_token": "ghu_x", "refresh_token": "ghr_x", "scope": ""} | extra)
    respx_mock.get("https://api.github.com/user", headers={"Authorization": "Bearer ghu_x"}).respond(
        json={"login": "octocat"}
    )
    g = await github.exchange("c-2", REDIRECT)
    assert (g.access_token, g.external_account, g.site_url) == ("ghu_x", "octocat", "https://github.com")
    assert g.expires_at == expires_at


async def test_github_error_body_with_http_200(github, respx_mock):
    respx_mock.post("https://github.com/login/oauth/access_token").respond(
        json={"error": "bad_verification_code", "error_description": "The code is incorrect"}
    )
    with pytest.raises(ApiError, match="The code is incorrect") as e:
        await github.exchange("c", REDIRECT)
    assert e.value.status == 502


@pytest.mark.parametrize("blank", [None, "", "  "])
def test_real_mode_requires_credentials(http, blank):
    settings = SETTINGS.model_copy(update={"github_client_id": blank})
    with pytest.raises(ValueError, match="GITHUB_APP_CLIENT_ID"):
        create_oauth_clients(settings, http, clock)
