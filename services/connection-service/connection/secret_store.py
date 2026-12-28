"""Kho token OAuth. Định dạng phải khớp ``libs/shared`` (Java): worker đọc trực tiếp dữ liệu ghi ở đây."""

import asyncio
import base64
import json
import logging
import os
import re
import secrets
import threading
from pathlib import Path
from typing import Protocol
from uuid import UUID

import httpx
from cryptography.hazmat.primitives.ciphers.aead import AESGCM

from connection.config import Settings
from connection.schemas import ConnectionProvider

log = logging.getLogger(__name__)

# Tên trường trong secret, khớp ConnectionSecrets (libs/contracts).
ACCESS_TOKEN = "access_token"
REFRESH_TOKEN = "refresh_token"
EXPIRES_AT = "expires_at"  # ISO-8601; vắng mặt = token không hết hạn
SCOPE = "scope"
ACCOUNT = "account"
SITE_URL = "site_url"
CLOUD_ID = "cloud_id"
MODE = "mode"  # fake | real: worker chọn client tương ứng

IV_BYTES = 12


def connection_path(org_id: UUID, provider: ConnectionProvider) -> str:
    return f"orgs/{org_id}/connections/{provider.value.lower()}"


def validate_path(path: str) -> str:
    if (
        not re.fullmatch(r"[A-Za-z0-9._\-/]+", path)
        or path.startswith("/")
        or path.endswith("/")
        or ".." in path
        or "//" in path
    ):
        raise ValueError(f"invalid secret path: {path}")
    return path


class SecretStore(Protocol):
    async def put(self, path: str, data: dict[str, str]) -> None:
        """Ghi đè toàn bộ dữ liệu tại path."""

    async def get(self, path: str) -> dict[str, str] | None: ...

    async def delete(self, path: str) -> None:
        """Không lỗi nếu path không tồn tại."""

    async def aclose(self) -> None: ...


class InMemorySecretStore:
    """Chỉ dùng cho test."""

    def __init__(self) -> None:
        self._data: dict[str, dict[str, str]] = {}

    async def put(self, path: str, data: dict[str, str]) -> None:
        self._data[validate_path(path)] = dict(data)

    async def get(self, path: str) -> dict[str, str] | None:
        data = self._data.get(validate_path(path))
        return None if data is None else dict(data)

    async def delete(self, path: str) -> None:
        self._data.pop(validate_path(path), None)

    async def aclose(self) -> None:
        pass


class LocalEncryptedFileSecretStore:
    """Bản dev: mỗi path một file ``<path>.secret`` = base64(iv[12] || AES-256-GCM), AAD = path."""

    def __init__(self, root: Path, key_base64: str):
        key = base64.b64decode(key_base64)
        if len(key) != 32:
            raise ValueError(f"local secret key must be 32 bytes (base64), got {len(key)}")
        self._root = root.resolve()
        self._cipher = AESGCM(key)
        self._lock = threading.Lock()

    async def put(self, path: str, data: dict[str, str]) -> None:
        await asyncio.to_thread(self._put, path, data)

    async def get(self, path: str) -> dict[str, str] | None:
        return await asyncio.to_thread(self._get, path)

    async def delete(self, path: str) -> None:
        await asyncio.to_thread(self._delete, path)

    async def aclose(self) -> None:
        pass

    def _put(self, path: str, data: dict[str, str]) -> None:
        file = self._file(path)
        iv = os.urandom(IV_BYTES)
        plain = json.dumps(data, ensure_ascii=False).encode()
        content = base64.b64encode(iv + self._cipher.encrypt(iv, plain, path.encode()))
        with self._lock:
            file.parent.mkdir(parents=True, exist_ok=True)
            tmp = file.with_name(file.name + ".tmp")
            tmp.write_bytes(content)
            tmp.replace(file)

    def _get(self, path: str) -> dict[str, str] | None:
        file = self._file(path)
        with self._lock:
            if not file.exists():
                return None
            raw = base64.b64decode(file.read_bytes())
        return json.loads(self._cipher.decrypt(raw[:IV_BYTES], raw[IV_BYTES:], path.encode()))

    def _delete(self, path: str) -> None:
        with self._lock:
            self._file(path).unlink(missing_ok=True)

    def _file(self, path: str) -> Path:
        return self._root / (validate_path(path) + ".secret")


class VaultSecretStore:
    """HashiCorp Vault, KV v2: ``<mount>/data/<prefix>/<path>``."""

    def __init__(self, uri: str, token: str, mount: str, prefix: str):
        self._mount = validate_path(mount)
        self._prefix = validate_path(prefix) + "/" if prefix else ""
        self._http = httpx.AsyncClient(
            base_url=f"{uri}/v1/", headers={"X-Vault-Token": token}, timeout=10
        )

    async def put(self, path: str, data: dict[str, str]) -> None:
        (await self._http.post(self._url("data", path), json={"data": data})).raise_for_status()

    async def get(self, path: str) -> dict[str, str] | None:
        res = await self._http.get(self._url("data", path))
        if res.status_code == 404:
            return None
        return res.raise_for_status().json()["data"]["data"]

    async def delete(self, path: str) -> None:
        # Xóa metadata = xóa vĩnh viễn mọi version.
        (await self._http.delete(self._url("metadata", path))).raise_for_status()

    async def aclose(self) -> None:
        await self._http.aclose()

    def _url(self, kind: str, path: str) -> str:
        return f"{self._mount}/{kind}/{self._prefix}{validate_path(path)}"


def create_secret_store(settings: Settings) -> SecretStore:
    match settings.secrets_backend:
        case "vault":
            if settings.vault_token is None:
                raise ValueError("VAULT_TOKEN is required when AIDLC_SECRETS_BACKEND=vault")
            log.info("SecretStore: Vault %s mount=%s", settings.vault_uri, settings.vault_mount)
            return VaultSecretStore(
                settings.vault_uri,
                settings.vault_token.get_secret_value(),
                settings.vault_mount,
                settings.vault_prefix,
            )
        case "local":
            root = Path(settings.secrets_directory)
            key = settings.secrets_key.get_secret_value() if settings.secrets_key else _dev_key(root)
            log.info("SecretStore: local encrypted files in %s", root.resolve())
            return LocalEncryptedFileSecretStore(root, key)
        case "memory":
            log.warning("SecretStore: in-memory (test only, secrets are lost on restart)")
            return InMemorySecretStore()


def _dev_key(root: Path) -> str:
    """Đọc hoặc sinh ``.master-key``. Khóa nằm cạnh dữ liệu nên chỉ dùng cho dev."""
    file = root / ".master-key"
    if file.exists():
        return file.read_text("ascii").strip()
    key = base64.b64encode(secrets.token_bytes(32)).decode()
    root.mkdir(parents=True, exist_ok=True)
    file.write_text(key, "ascii")
    log.warning("SecretStore: generated dev key at %s (DEV ONLY)", file.resolve())
    return key
