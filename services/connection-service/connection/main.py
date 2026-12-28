import asyncio
import logging
from collections.abc import AsyncIterator
from contextlib import asynccontextmanager, suppress

import httpx
import uvicorn
from fastapi import FastAPI, Request
from fastapi.responses import JSONResponse
from sqlalchemy import text

from connection.config import Settings
from connection.database import create_engine, create_session_factory
from connection.errors import install_error_handlers
from connection.oauth import Clock, create_oauth_clients, utc_now
from connection.router import fake_router, router
from connection.secret_store import create_secret_store
from connection.security import TokenVerifier
from connection.service import ConnectionService

log = logging.getLogger(__name__)

PURGE_INITIAL_DELAY_SECONDS = 60
PURGE_INTERVAL_SECONDS = 300


def create_app(settings: Settings | None = None, clock: Clock = utc_now) -> FastAPI:
    settings = settings or Settings()
    engine = create_engine(settings.db_url)
    http = httpx.AsyncClient(timeout=10)
    secret_store = create_secret_store(settings)
    service = ConnectionService(
        create_session_factory(engine),
        create_oauth_clients(settings, http, clock),
        secret_store,
        settings,
        clock,
    )

    @asynccontextmanager
    async def lifespan(_: FastAPI) -> AsyncIterator[None]:
        purge = asyncio.create_task(_purge_loop(service)) if settings.purge_enabled else None
        try:
            yield
        finally:
            if purge:
                purge.cancel()
                with suppress(asyncio.CancelledError):
                    await purge
            await http.aclose()
            await secret_store.aclose()
            await engine.dispose()

    app = FastAPI(title="AIDLC Connection Service", lifespan=lifespan)
    app.state.settings = settings
    app.state.engine = engine
    app.state.secret_store = secret_store
    app.state.service = service
    app.state.token_verifier = TokenVerifier(settings)
    install_error_handlers(app)
    app.include_router(router)
    if settings.mode == "fake":
        app.include_router(fake_router)
    app.add_api_route("/health", _health, methods=["GET"])
    return app


async def _health(request: Request) -> JSONResponse:
    try:
        async with asyncio.timeout(3), request.app.state.engine.connect() as connection:
            await connection.execute(text("select 1"))
    except Exception as e:
        log.warning("health check failed: %s", type(e).__name__)
        return JSONResponse({"status": "DOWN"}, 503)
    return JSONResponse({"status": "UP"})


async def _purge_loop(service: ConnectionService) -> None:
    await asyncio.sleep(PURGE_INITIAL_DELAY_SECONDS)
    while True:
        try:
            await service.purge_expired_states()
        except Exception:
            log.exception("cannot purge expired OAuth states")
        await asyncio.sleep(PURGE_INTERVAL_SECONDS)


def run() -> None:
    logging.basicConfig(level=logging.INFO, format="%(asctime)s %(levelname)s %(name)s: %(message)s")
    logging.getLogger("httpx").setLevel(logging.WARNING)
    settings = Settings()
    # Không bật access log: URL callback chứa code và state.
    uvicorn.run(create_app(settings), host=settings.host, port=settings.port, access_log=False)


if __name__ == "__main__":
    run()
