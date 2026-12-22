# AIDLC

Hệ thống AIDLC: người dùng nhập ý định, agent soạn tài liệu yêu cầu/thiết kế, chia task và viết code; con người duyệt ở hai điểm (tài liệu, Pull Request). Kiến trúc: `requirement/De-xuat-he-thong-AIDLC.md`. Kế hoạch: `docs/plan.md` (tiến độ), `docs/implementation-plan.md` (plan chi tiết đã duyệt). Quyết định: `docs/decisions.md`.

> Đang implement theo mốc. README đầy đủ (cấu hình kết nối thật, chỗ thay `StubAgentRunner`) hoàn thiện ở M9.

## Yêu cầu

- Docker Desktop (Compose v2)
- JDK 17+ để chạy Gradle trên máy (JDK 21 được Gradle tự tải qua toolchain). Không cần cài Gradle: dùng `./gradlew`.

## Cấu trúc

```
gateway/            API Gateway (Spring Cloud Gateway)
backend/            Modular monolith (Spring Boot + Spring Modulith)
worker/             Temporal worker
libs/contracts      DTO, event, workflow interface dùng chung
libs/integrations   Confluence, Jira, GitHub (thật + fake)
libs/agent-contracts  Interface agent + StubAgentRunner
libs/shared         SecretStore, ObjectStore
skills/             Skill của agent, stage-graph.json
infra/              docker-compose, Dockerfile, init DB
docs/               plan, decisions
```

## Build và test

```bash
./gradlew build
```

## Chạy local

```bash
# Toàn bộ hệ thống (build image cho gateway/backend/worker)
docker compose -f infra/docker-compose.yml up -d --build

# Chỉ hạ tầng, rồi chạy app bằng gradle
docker compose -f infra/docker-compose.yml up -d postgres temporal temporal-ui rabbitmq redis s3 vault
./gradlew :backend:bootRun
```

| Dịch vụ | URL |
|---|---|
| Gateway | http://localhost:8080 |
| Backend | http://localhost:8081/actuator/health |
| Worker | http://localhost:8082/actuator/health |
| Temporal UI | http://localhost:8233 |
| RabbitMQ management | http://localhost:15672 (aidlc / aidlc) |
| Object storage (S3 API, SeaweedFS) | http://localhost:8333 (access key `aidlc` / `aidlc-secret`) |
| Vault | http://localhost:8200 (token `aidlc-dev-root`) |
