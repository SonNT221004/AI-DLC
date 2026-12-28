"""Lỗi trả về client dưới dạng RFC 9457 problem detail."""

import logging
from collections.abc import Mapping
from http import HTTPStatus

from fastapi import FastAPI, Request
from fastapi.exceptions import RequestValidationError
from fastapi.responses import JSONResponse
from starlette.exceptions import HTTPException

log = logging.getLogger(__name__)


class ApiError(Exception):
    def __init__(self, status: HTTPStatus, detail: str):
        super().__init__(detail)
        self.status = status
        self.detail = detail

    @classmethod
    def bad_request(cls, detail: str) -> "ApiError":
        return cls(HTTPStatus.BAD_REQUEST, detail)

    @classmethod
    def unauthorized(cls, detail: str) -> "ApiError":
        return cls(HTTPStatus.UNAUTHORIZED, detail)

    @classmethod
    def forbidden(cls, detail: str) -> "ApiError":
        return cls(HTTPStatus.FORBIDDEN, detail)

    @classmethod
    def not_found(cls, detail: str) -> "ApiError":
        return cls(HTTPStatus.NOT_FOUND, detail)

    @classmethod
    def bad_gateway(cls, detail: str) -> "ApiError":
        """Dịch vụ phụ thuộc (provider OAuth, JWKS) lỗi."""
        return cls(HTTPStatus.BAD_GATEWAY, detail)


def _problem(
    request: Request, status: int, detail: str, headers: Mapping[str, str] | None = None
) -> JSONResponse:
    body = {
        "type": "about:blank",
        "title": HTTPStatus(status).phrase,
        "status": int(status),
        "detail": detail,
        "instance": request.url.path,
    }
    return JSONResponse(body, status, headers, media_type="application/problem+json")


def install_error_handlers(app: FastAPI) -> None:
    @app.exception_handler(ApiError)
    async def api_error(request: Request, e: ApiError) -> JSONResponse:
        if e.status >= 500:
            log.warning("upstream error: %s", e.detail)
        headers = {"WWW-Authenticate": "Bearer"} if e.status == HTTPStatus.UNAUTHORIZED else None
        return _problem(request, e.status, e.detail, headers)

    @app.exception_handler(RequestValidationError)
    async def invalid_request(request: Request, e: RequestValidationError) -> JSONResponse:
        # Backend Java trả 400 cho lỗi validate (FastAPI mặc định 422).
        detail = "; ".join(sorted(f"{err['loc'][-1]}: {err['msg']}" for err in e.errors()))
        return _problem(request, HTTPStatus.BAD_REQUEST, detail)

    @app.exception_handler(HTTPException)
    async def http_error(request: Request, e: HTTPException) -> JSONResponse:
        return _problem(request, e.status_code, str(e.detail), e.headers)

    @app.exception_handler(Exception)
    async def unexpected(request: Request, e: Exception) -> JSONResponse:
        # Starlette vẫn raise lại để uvicorn ghi stack trace; client không thấy chi tiết.
        return _problem(request, HTTPStatus.INTERNAL_SERVER_ERROR, "internal error")
