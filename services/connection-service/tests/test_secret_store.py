import base64
import json
from pathlib import Path

import pytest
from cryptography.exceptions import InvalidTag

from connection.config import Settings
from connection.secret_store import (
    LocalEncryptedFileSecretStore,
    VaultSecretStore,
    create_secret_store,
    validate_path,
)

KEY = base64.b64encode(bytes(range(32))).decode()
PATH = "orgs/11111111-1111-1111-1111-111111111111/connections/atlassian"
VAULT = "http://vault:8200/v1/secret"


async def test_reads_file_written_by_java():
    """Fixture do LocalEncryptedFileSecretStore (libs/shared, Java) ghi với khóa KEY."""
    store = LocalEncryptedFileSecretStore(Path(__file__).parent / "fixtures/java-secrets", KEY)
    assert await store.get(PATH) == {
        "access_token": "at-java",
        "account": "Công ty",
        "expires_at": "2026-01-01T01:00:00Z",
        "mode": "real",
    }


async def test_local_round_trip(tmp_path):
    store = LocalEncryptedFileSecretStore(tmp_path, KEY)
    assert await store.get(PATH) is None
    await store.put(PATH, {"access_token": "old"})
    await store.put(PATH, {"access_token": "tok-é"})
    assert await store.get(PATH) == {"access_token": "tok-é"}
    assert [f.name for f in tmp_path.rglob("*") if f.is_file()] == ["atlassian.secret"]
    assert b"tok" not in base64.b64decode((tmp_path / f"{PATH}.secret").read_bytes())
    await store.delete(PATH)
    await store.delete(PATH)
    assert await store.get(PATH) is None


async def test_file_moved_to_another_path_cannot_be_decrypted(tmp_path):
    store = LocalEncryptedFileSecretStore(tmp_path, KEY)
    await store.put("orgs/a", {"k": "v"})
    (tmp_path / "orgs/a.secret").rename(tmp_path / "orgs/b.secret")
    with pytest.raises(InvalidTag):
        await store.get("orgs/b")


async def test_dev_key_is_generated_once(tmp_path):
    settings = Settings(secrets_backend="local", secrets_directory=str(tmp_path))
    await create_secret_store(settings).put(PATH, {"k": "v"})
    assert await create_secret_store(settings).get(PATH) == {"k": "v"}


@pytest.mark.parametrize("path", ["", "/a", "a/", "a//b", "a/../b", "a b", "a\n"])
def test_invalid_paths(path):
    with pytest.raises(ValueError):
        validate_path(path)


async def test_vault_kv2(respx_mock):
    store = VaultSecretStore("http://vault:8200", "root", "secret", "aidlc")
    put = respx_mock.post(f"{VAULT}/data/aidlc/{PATH}", headers={"X-Vault-Token": "root"}).respond(json={})
    respx_mock.get(f"{VAULT}/data/aidlc/{PATH}").respond(json={"data": {"data": {"k": "v"}}})
    respx_mock.get(f"{VAULT}/data/aidlc/none").respond(404, json={"errors": []})
    respx_mock.delete(f"{VAULT}/metadata/aidlc/{PATH}").respond(204)

    await store.put(PATH, {"k": "v"})
    assert json.loads(put.calls.last.request.content) == {"data": {"k": "v"}}
    assert await store.get(PATH) == {"k": "v"}
    assert await store.get("none") is None
    await store.delete(PATH)
    await store.aclose()


def test_vault_requires_token():
    with pytest.raises(ValueError, match="VAULT_TOKEN"):
        create_secret_store(Settings(secrets_backend="vault", vault_token=None))
