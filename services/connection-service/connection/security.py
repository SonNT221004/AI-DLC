"""Xác thực JWT RS256 do backend phát và kiểm tra quyền theo org."""

import asyncio
import base64
import re
from dataclasses import dataclass
from enum import StrEnum
from typing import Annotated, Any
from uuid import UUID

import jwt
from cryptography.hazmat.primitives.serialization import load_der_public_key
from fastapi import Depends, Request

from connection.config import Settings
from connection.errors import ApiError

ISSUER = "aidlc"
LEEWAY_SECONDS = 60  # bằng mặc định của Spring Security
# Khoảng cách tối thiểu giữa hai lần tải lại JWKS vì kid lạ: token rác không làm dội request vào backend.
JWKS_COOLDOWN_SECONDS = 5


class Role(StrEnum):
    ADMIN = "ADMIN"
    MEMBER = "MEMBER"
    REVIEWER = "REVIEWER"


@dataclass(frozen=True)
class CurrentUser:
    """User của request; token gắn với đúng một org."""

    user_id: UUID
    org_id: UUID
    role: Role

    def require_org(self, org_id: UUID, *roles: Role) -> None:
        """Token của org khác → 404 (không tiết lộ org tồn tại). Không nêu role = mọi thành viên."""
        if self.org_id != org_id:
            raise ApiError.not_found("org not found")
        if roles and self.role is not Role.ADMIN and self.role not in roles:
            raise ApiError.forbidden(f"requires role [{', '.join(roles)}]")


class TokenVerifier:
    def __init__(self, settings: Settings):
        self._static_key: Any = _load_pem(settings.jwt_public_key) if settings.jwt_public_key else None
        # Có cache; gặp kid lạ thì tải lại JWKS (backend dev sinh khóa mới mỗi lần khởi động).
        self._jwks = jwt.PyJWKClient(
            settings.jwks_uri, timeout=5, cooldown_duration=JWKS_COOLDOWN_SECONDS
        )

    async def verify(self, token: str) -> CurrentUser:
        try:
            claims = jwt.decode(
                token,
                await self._key(token),
                algorithms=["RS256"],
                issuer=ISSUER,
                leeway=LEEWAY_SECONDS,
                options={"require": ["exp", "iss", "sub"], "verify_aud": False},
            )
        except jwt.PyJWKClientConnectionError as e:
            raise ApiError.bad_gateway("cannot load token signing keys") from e
        except jwt.PyJWTError as e:
            raise ApiError.unauthorized("invalid token") from e
        try:
            return CurrentUser(UUID(claims["sub"]), UUID(claims["org"]), Role(claims["role"]))
        except (KeyError, ValueError, TypeError, AttributeError) as e:
            raise ApiError.unauthorized("malformed token") from e

    async def _key(self, token: str) -> Any:
        if self._static_key is not None:
            return self._static_key
        # PyJWKClient gọi HTTP đồng bộ.
        return (await asyncio.to_thread(self._jwks.get_signing_key_from_jwt, token)).key


def _load_pem(pem: str) -> Any:
    """Chấp nhận PEM mất xuống dòng (hay gặp khi truyền qua biến môi trường), như bản Java."""
    body = re.sub(r"-----(BEGIN|END) [A-Z ]+-----|\s", "", pem)
    return load_der_public_key(base64.b64decode(body))


async def current_user(request: Request) -> CurrentUser:
    scheme, _, token = request.headers.get("Authorization", "").partition(" ")
    if scheme.lower() != "bearer" or not token.strip():
        raise ApiError.unauthorized("authentication required")
    return await request.app.state.token_verifier.verify(token.strip())


CurrentUserDep = Annotated[CurrentUser, Depends(current_user)]
