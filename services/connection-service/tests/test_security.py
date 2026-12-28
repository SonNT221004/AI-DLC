import time

import jwt
import pytest
from cryptography.hazmat.primitives.asymmetric import rsa

from conftest import KEY, PUBLIC_PEM, Session
from connection import security
from connection.config import Settings
from connection.errors import ApiError
from connection.security import TokenVerifier

OTHER_KEY = rsa.generate_private_key(public_exponent=65537, key_size=2048)


async def test_only_admins_connect_but_members_can_list(client):
    for role in ("MEMBER", "REVIEWER"):
        user = Session(role)
        res = await client.post(user.url("/GITHUB/authorize"), headers=user.auth)
        assert res.status_code == 403
        assert res.json()["detail"] == "requires role [ADMIN]"
        assert (await client.delete(user.url("/GITHUB"), headers=user.auth)).status_code == 403
        assert (await client.get(user.url(), headers=user.auth)).status_code == 200


async def test_other_org_is_not_found(client):
    res = await client.get(Session().url(), headers=Session().auth)
    assert res.status_code == 404
    assert res.headers["content-type"] == "application/problem+json"
    body = res.json()
    assert body.pop("instance").startswith("/api/orgs/")
    assert body == {"type": "about:blank", "title": "Not Found", "status": 404, "detail": "org not found"}


async def test_invalid_path_is_400_not_422(client):
    admin = Session()
    res = await client.post(admin.url("/gitlab/authorize"), headers=admin.auth)
    assert res.status_code == 400
    assert res.json()["detail"].startswith("provider: ")
    assert (await client.get("/api/orgs/not-a-uuid/connections", headers=admin.auth)).status_code == 400


async def test_missing_token_wins_over_invalid_path(client):
    res = await client.post(Session().url("/gitlab/authorize"))
    assert res.status_code == 401
    assert res.headers["www-authenticate"] == "Bearer"


@pytest.mark.parametrize(
    "token",
    [
        pytest.param(lambda s: s.token(exp=int(time.time()) - 120), id="expired"),
        pytest.param(lambda s: s.token(exp=None), id="no-exp"),
        pytest.param(lambda s: s.token(iss="evil"), id="issuer"),
        pytest.param(lambda s: s.token(key=OTHER_KEY), id="signature"),
        pytest.param(lambda s: s.token(role="ROOT"), id="role"),
        pytest.param(lambda s: s.token(org=None), id="no-org"),
        pytest.param(lambda s: jwt.encode({"sub": "x"}, "k" * 32, "HS256"), id="hs256"),
        pytest.param(lambda s: jwt.encode({"sub": "x"}, None, "none"), id="alg-none"),
        pytest.param(lambda s: "garbage", id="garbage"),
    ],
)
async def test_bad_tokens(client, token):
    s = Session()
    res = await client.get(s.url(), headers={"Authorization": f"Bearer {token(s)}"})
    assert res.status_code == 401


async def test_clock_skew_is_tolerated(client):
    s = Session()
    token = s.token(exp=int(time.time()) - 30)
    assert (await client.get(s.url(), headers={"Authorization": f"Bearer {token}"})).status_code == 200


async def test_pem_without_newlines_is_accepted():
    s = Session()
    verifier = TokenVerifier(Settings(jwt_public_key=PUBLIC_PEM.replace("\n", "")))
    assert (await verifier.verify(s.token())).user_id == s.user_id


class Jwks:
    """Máy chủ JWKS giả; PyJWKClient dùng urllib nên phải là HTTP thật."""

    def __init__(self):
        self.keys = {}
        self.requests = 0

    def set(self, **keys: rsa.RSAPrivateKey):
        self.keys = {
            kid: jwt.algorithms.RSAAlgorithm.to_jwk(k.public_key(), as_dict=True) | {"kid": kid, "use": "sig"}
            for kid, k in keys.items()
        }


@pytest.fixture
def jwks():
    import json
    import threading
    from http.server import BaseHTTPRequestHandler, HTTPServer

    state = Jwks()

    class Handler(BaseHTTPRequestHandler):
        def do_GET(self):
            state.requests += 1
            body = json.dumps({"keys": list(state.keys.values())}).encode()
            self.send_response(200)
            self.end_headers()
            self.wfile.write(body)

        def log_message(self, *_):
            pass

    server = HTTPServer(("127.0.0.1", 0), Handler)
    threading.Thread(target=server.serve_forever, daemon=True).start()
    state.url = f"http://127.0.0.1:{server.server_port}/jwks.json"
    yield state
    server.shutdown()
    server.server_close()


async def test_jwks_is_cached_and_reloaded_for_unknown_kid(jwks, monkeypatch):
    monkeypatch.setattr(security, "JWKS_COOLDOWN_SECONDS", 0)
    jwks.set(k1=KEY)
    verifier = TokenVerifier(Settings(jwks_uri=jwks.url))
    s = Session()
    for _ in range(3):
        await verifier.verify(s.token(headers={"kid": "k1"}))
    assert jwks.requests == 1

    jwks.set(k2=OTHER_KEY)
    await verifier.verify(s.token(key=OTHER_KEY, headers={"kid": "k2"}))
    assert jwks.requests == 2

    with pytest.raises(ApiError) as e:
        await verifier.verify(s.token(headers={"kid": "unknown"}))
    assert e.value.status == 401


async def test_unknown_kids_do_not_flood_jwks(jwks):
    jwks.set(k1=KEY)
    verifier = TokenVerifier(Settings(jwks_uri=jwks.url))
    for i in range(5):
        with pytest.raises(ApiError):
            await verifier.verify(Session().token(headers={"kid": f"junk-{i}"}))
    assert jwks.requests == 1


async def test_unreachable_jwks_is_bad_gateway():
    verifier = TokenVerifier(Settings(jwks_uri="http://127.0.0.1:1/jwks.json"))
    with pytest.raises(ApiError) as e:
        await verifier.verify(Session().token(headers={"kid": "k1"}))
    assert e.value.status == 502
