from typing import Annotated
from uuid import UUID

from fastapi import APIRouter, Depends, Request, status
from fastapi.responses import RedirectResponse

from connection.config import CALLBACK_PATH
from connection.errors import ApiError
from connection.oauth import FAKE_AUTHORIZE_PATH, FAKE_CODE_PREFIX, with_query
from connection.schemas import AuthorizationView, ConnectionProvider, ConnectionView
from connection.security import CurrentUserDep, Role
from connection.service import ConnectionService

router = APIRouter()
fake_router = APIRouter()
"""Chỉ gắn vào app khi mode=fake."""


def _service(request: Request) -> ConnectionService:
    return request.app.state.service


ServiceDep = Annotated[ConnectionService, Depends(_service)]


@router.get("/api/orgs/{org_id}/connections")
async def list_connections(org_id: UUID, user: CurrentUserDep, service: ServiceDep) -> list[ConnectionView]:
    user.require_org(org_id)
    return await service.list(org_id)


@router.post("/api/orgs/{org_id}/connections/{provider}/authorize")
async def authorize(
    org_id: UUID, provider: ConnectionProvider, user: CurrentUserDep, service: ServiceDep
) -> AuthorizationView:
    """Admin bắt đầu kết nối; web app chuyển trình duyệt tới ``authorizationUrl``."""
    user.require_org(org_id, Role.ADMIN)
    return await service.start_authorization(org_id, provider, user.user_id)


@router.delete("/api/orgs/{org_id}/connections/{provider}", status_code=status.HTTP_204_NO_CONTENT)
async def disconnect(
    org_id: UUID, provider: ConnectionProvider, user: CurrentUserDep, service: ServiceDep
) -> None:
    user.require_org(org_id, Role.ADMIN)
    await service.disconnect(org_id, provider)


@router.get(CALLBACK_PATH)
async def callback(
    service: ServiceDep, state: str | None = None, code: str | None = None, error: str | None = None
) -> ConnectionView:
    """Provider chuyển trình duyệt về đây. Không có JWT: xác thực bằng state dùng một lần
    đã gắn org + user lúc bắt đầu."""
    return await service.complete(state, code, error)


@fake_router.get(FAKE_AUTHORIZE_PATH)
async def fake_authorize(request: Request, state: str, redirect_uri: str) -> RedirectResponse:
    """Trang đồng ý giả: đồng ý ngay. Chỉ chuyển về đúng callback đã cấu hình (tránh open redirect)."""
    if redirect_uri != request.app.state.settings.callback_url:
        raise ApiError.bad_request("redirect_uri does not match the configured callback")
    location = with_query(redirect_uri, {"code": FAKE_CODE_PREFIX + state[:8], "state": state})
    return RedirectResponse(location, status.HTTP_302_FOUND)
