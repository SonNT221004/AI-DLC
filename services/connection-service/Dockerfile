# Build context là thư mục services/connection-service.
FROM python:3.13-slim
WORKDIR /app
ENV PYTHONUNBUFFERED=1 PYTHONDONTWRITEBYTECODE=1

COPY pyproject.toml ./
COPY connection ./connection
RUN pip install --no-cache-dir .
COPY alembic.ini ./
COPY migrations ./migrations

RUN useradd --system app && chown app /app
USER app
EXPOSE 8083
CMD ["sh", "-c", "alembic upgrade head && exec python -m connection.main"]
