# AIDLC

Hệ thống AIDLC: người dùng nhập ý định, agent soạn tài liệu yêu cầu và thiết kế, chia unit rồi viết code theo BDD. Con người duyệt ở hai điểm: tài liệu và Pull Request.

- Kiến trúc: `requirement/De-xuat-he-thong-AIDLC.md`
- Quy trình: `requirement/Tài liệu AIDLC - Phase 0 đến Phase 2.md` (12 bước Requirement Gathering) và `requirement/Tai-lieu-AIDLC-BDD-Flow.md` (Construction)
- Tiến độ: `docs/plan.md`. Plan chi tiết: `docs/implementation-plan.md`. Quyết định: `docs/decisions.md`

> Agent hiện là **`StubAgentRunner`**: sinh tài liệu và code mẫu hợp lệ để toàn bộ luồng chạy được end-to-end. Phần agent thật (M7) đang hoãn, xem [Thay StubAgentRunner](#thay-stubagentrunner-bằng-agent-thật).

## Kiến trúc

```
trình duyệt ──► gateway :8080 ──► backend :8081 ──► Temporal ◄── worker :8082 ──► Confluence / Jira / GitHub
                 JWT, rate limit     modular monolith               workflow + activity    (thật hoặc fake)
                 (Redis), CORS       userorg, connection,           RG 12 bước,
                                     project, notification          Construction BDD
                                        ▲                                │
                                        └──── RabbitMQ aidlc.events ◄────┘ (event: tài liệu cần duyệt, PR cần review, ...)
GitHub webhook ──► gateway ──► backend (HMAC) ──► signal reviewResult
trình duyệt ──► S3 (pre-signed URL do backend ký) để tải tài liệu
```

| Thành phần | Vai trò |
|---|---|
| `gateway/` | Spring Cloud Gateway: verify JWT (JWKS của backend), rate limit Redis, CORS, `X-Request-Id`. Webhook đi qua không cần JWT |
| `backend/` | Spring Boot + Spring Modulith. 4 module, mỗi module một schema Postgres: `userorg` (org, user, role, JWT), `connection` (OAuth Atlassian/GitHub, token trong Vault), `project` (project, job, tài liệu, webhook, SSE; giữ `WorkflowClient`), `notification` (consumer RabbitMQ, chống trùng) |
| `worker/` | Temporal worker: workflow `AidlcJob` (RG → chờ duyệt → Construction → PR → chờ review) và child workflow từng unit |
| `libs/contracts` | DTO, event, interface workflow (signal, query) dùng chung |
| `libs/integrations` | Client Confluence, Jira, GitHub: bản thật (REST, JGit) và bản fake (bộ nhớ + git bare repo) |
| `libs/agent-contracts` | `AgentRunner` (điểm nối agent), `StubAgentRunner`, `FailureInjection` |
| `libs/shared` | `SecretStore` (Vault, file AES-GCM, bộ nhớ), `ObjectStore` (S3, file, bộ nhớ; có pre-sign) |
| `skills/` | `stage-graph.json` (các bước, điều kiện, input/output) |
| `infra/` | docker-compose, Dockerfile, script khởi tạo DB |
| `scripts/` | smoke test từng mốc, `e2e.sh`, `kill-worker-test.sh` |

## Yêu cầu

- Docker Desktop (Compose v2)
- JDK 17+ để chạy Gradle (JDK 21 được Gradle tự tải qua toolchain). Không cần cài Gradle, dùng `./gradlew`
- Để chạy script: bash (Git Bash trên Windows), curl, python 3, openssl

## Build và test

```bash
./gradlew build
```

Gồm unit test, test workflow (Temporal test server, time-skipping, worker không cache nên mọi test đều replay), kiểm tra ranh giới module (Spring Modulith, ArchUnit, quét `@Table(schema)` và SQL native) và integration test bằng Testcontainers (Postgres, RabbitMQ, Redis, SeaweedFS). Cần Docker đang chạy.

## Chạy local

```bash
# Toàn bộ hệ thống (build image cho gateway, backend, worker)
docker compose -f infra/docker-compose.yml up -d --build

# Hoặc chỉ hạ tầng, rồi chạy app bằng gradle
docker compose -f infra/docker-compose.yml up -d postgres temporal temporal-ui rabbitmq redis s3 vault
./gradlew :backend:bootRun      # cổng 8081
./gradlew :worker:bootRun       # cổng 8082
./gradlew :gateway:bootRun      # cổng 8080
```

| Dịch vụ | URL |
|---|---|
| Gateway (API cho web app) | http://localhost:8080/api/... |
| Backend | http://localhost:8081/actuator/health |
| Worker | http://localhost:8082/actuator/health |
| Temporal UI | http://localhost:8233 |
| RabbitMQ management | http://localhost:15672 (aidlc / aidlc) |
| Object storage (S3 API, SeaweedFS) | http://localhost:8333 (access key `aidlc` / `aidlc-secret`) |
| Vault | http://localhost:8200 (token `aidlc-dev-root`) |

Compose chạy mọi thứ ở chế độ **fake**: OAuth giả, Confluence/Jira/GitHub fake trong worker, agent là `StubAgentRunner`. Không cần tài khoản ngoài.

## Kiểm tra end-to-end

```bash
bash scripts/e2e.sh            # luồng đầy đủ
bash scripts/kill-worker-test.sh   # kill worker giữa Construction, job chạy tiếp
```

`e2e.sh` đi qua gateway như web app:

1. Tạo org/user, kết nối Atlassian + GitHub (OAuth fake), tạo project, nhập ý định.
2. Requirement Gathering: 12 bước (cộng giai đoạn 0) → notification "Tài liệu yêu cầu cần duyệt" → góp ý 2.3 → chạy lại 2.3..2.8 → duyệt bản 1.
3. Construction cho 2 unit theo DAG (unit-2 phụ thuộc unit-1): 3.1 ‖ 3.2→3.3 → LOCK → 3.5a ‖ 3.5b → commit. Script khởi động lại worker với lỗi cố ý ở 3.6, nên lượt đầu Cổng G không đạt → FIX → 3.5a → 3.6 → G đạt → PR → notification "Pull Request cần review".
4. Reviewer "Request changes" trên GitHub fake → webhook (qua gateway, có chữ ký HMAC) → 3.5a → PR cũ được cập nhật.
5. Reviewer merge → webhook → `human-signoff.md` + tag → `COMPLETED`.
6. Trong suốt quá trình, một kết nối SSE qua gateway ghi lại mọi trạng thái và kết thúc bằng event `end`.

`kill-worker-test.sh`:

1. Mỗi bước agent của stub chờ thêm 3 giây.
2. Đúng lúc unit đang chạy, `docker compose kill worker` (SIGKILL), đợi, rồi bật lại.
3. Kiểm tra:
   - job tới `AWAITING_PR_REVIEW` rồi `COMPLETED`;
   - không quay lại Requirement Gathering, tài liệu RG không có phiên bản mới;
   - history Temporal: chỉ activity đang chạy lúc kill được giao lại ("Heartbeat timeout"), sau khoảng 30 giây.

Smoke test từng mốc: `scripts/smoke-m2.sh` … `smoke-m8.sh` (M8: JWT, rate limit, CORS, pre-signed URL).

Dev endpoint của GitHub fake (worker, chỉ khi `AIDLC_INTEGRATIONS_MODE=fake`): `POST http://localhost:8082/dev/fake-github/orgs/{org}/repos/{owner}/{repo}/pulls/{n}/merge|request-changes|close`. GitHub fake giao webhook tới backend như GitHub thật.

## API chính (qua gateway)

| | |
|---|---|
| `POST /api/signup`, `POST /api/auth/token` | tạo org + admin; lấy JWT |
| `POST /api/orgs/{org}/connections/{ATLASSIAN\|GITHUB}/authorize` | bắt đầu OAuth (trả URL authorize) |
| `POST /api/orgs/{org}/projects`, `POST .../projects/{p}/jobs` | tạo project; bắt đầu job từ ý định |
| `GET /api/orgs/{org}/jobs/{job}` | trạng thái (DB + `live` từ workflow) |
| `GET /api/orgs/{org}/jobs/{job}/events` | **SSE** tiến độ (xem dưới) |
| `GET .../jobs/{job}/documents`, `.../documents/link?path=&version=` | phiên bản tài liệu; link tải (pre-signed S3, 5 phút) |
| `POST .../jobs/{job}/approve`, `/changes` | duyệt tài liệu; góp ý |
| `POST .../jobs/{job}/review`, `/resolve-blocked`, `/cancel` | kết quả review PR (ngoài webhook); xử lý job BLOCKED; hủy |
| `GET /api/orgs/{org}/notifications` | notification in-app |
| `POST /api/webhooks/github` | webhook GitHub (HMAC `X-Hub-Signature-256`) |

### SSE `/jobs/{job}/events`

| Event | Nội dung |
|---|---|
| `job` | `JobView` đầy đủ (kèm `live`: unit, Cổng G, outputs). Gửi khi kết nối, rồi mỗi khi view đổi |
| `event` | event nghiệp vụ từ worker (`requirement_gathering.completed`, `development.completed`, `job.blocked`, ...) |
| `end` | job kết thúc (`state`, `reason`, `releaseTag`), server đóng stream |
| `:keepalive` | comment mỗi 15 giây |

- Cần header `Authorization`. `EventSource` của trình duyệt không gửi được header, nên dùng `fetch` đọc stream hoặc thư viện như `@microsoft/fetch-event-source`. Token không đi qua query string để không bị ghi vào log.
- Kết nối lại thì event `job` đầu tiên là ảnh chụp đầy đủ, không cần `Last-Event-ID`.
- Nhiều instance backend: đặt `AIDLC_SSE_FANOUT=redis` (compose đã bật).

## Cấu hình với dịch vụ thật

Biến môi trường chính (xem `application.yml` của từng app):

| Biến | App | Ý nghĩa |
|---|---|---|
| `AIDLC_INTEGRATIONS_MODE=real` | backend, worker | Dùng Confluence/Jira/GitHub thật (backend: OAuth thật; worker: client REST/JGit thật) |
| `ATLASSIAN_CLIENT_ID`, `ATLASSIAN_CLIENT_SECRET` | backend, worker | OAuth 2.0 (3LO) app của Atlassian; worker cần để refresh token |
| `GITHUB_APP_CLIENT_ID`, `GITHUB_APP_CLIENT_SECRET` | backend, worker | GitHub App (user-to-server OAuth) |
| `AIDLC_CONNECTIONS_PUBLIC_BASE_URL` | backend | URL công khai của gateway. Callback OAuth: `<url>/api/connections/oauth/callback` |
| `AIDLC_GITHUB_WEBHOOK_SECRET` | backend | Secret webhook của GitHub App. Webhook URL: `<gateway>/api/webhooks/github`, event `pull_request`, `pull_request_review` |
| `AIDLC_JWT_PRIVATE_KEY`, `AIDLC_JWT_PUBLIC_KEY`, `AIDLC_JWT_KEY_ID` | backend | Cặp khóa RS256 (PEM). Không đặt thì sinh khóa tạm mỗi lần khởi động (chỉ dev). Xoay khóa thì đổi `KEY_ID` |
| `AIDLC_SECRETS_BACKEND=vault`, `VAULT_URI`, `VAULT_TOKEN` | backend, worker | Nơi lưu token OAuth (KV v2) |
| `AIDLC_STORAGE_BACKEND=s3`, `S3_ENDPOINT`, `S3_ACCESS_KEY`, `S3_SECRET_KEY`, `S3_BUCKET` | backend, worker | Kho tài liệu đầu ra |
| `S3_PUBLIC_ENDPOINT` | backend | Host S3 mà trình duyệt truy cập được (chữ ký pre-signed URL gắn với host) |
| `AIDLC_CORS_ORIGINS` | gateway | Origin của web app, phân tách bởi dấu phẩy |
| `AIDLC_RATE_{AUTH,WEBHOOK,API}_{REPLENISH,BURST}` | gateway | Mức rate limit (token bucket) |
| `TEMPORAL_ADDRESS`, `TEMPORAL_NAMESPACE` | backend, worker | Temporal cluster |

## Thay StubAgentRunner bằng agent thật

Workflow gọi agent qua đúng một interface, `com.aidlc.agent.AgentRunner` (`libs/agent-contracts`). Activity `runAgentStep` gọi `AgentRunner.run(request, workspace)` cho mỗi bước có Lead là agent (1.1–2.8, 3.1, 3.2, 3.3, 3.5a, 3.5b, 3.6).

1. Viết class implement `AgentRunner`:
   - đọc input bằng `workspace.read(path)`;
   - ghi **đúng** các output mà `skills/stage-graph.json` khai báo cho bước đó bằng `workspace.write(path, bytes)`;
   - lỗi tạm thời ném `AgentException` với `retryable = true`.
2. Khai báo nó là bean trong [worker/src/main/java/com/aidlc/worker/config/AgentRunnerConfig.java](worker/src/main/java/com/aidlc/worker/config/AgentRunnerConfig.java). Bean stub có `@ConditionalOnMissingBean`, nên sẽ tự tắt.
3. Không cần sửa workflow. Activity đã có heartbeat tự động (worker chết thì Temporal giao lại sau 30 giây). Khi agent tự heartbeat và dừng được giữa chừng, chuyển `ActivityPolicies.AGENT` sang `TRY_CANCEL`, để hủy job dừng được agent đang chạy (D-M6.8).

Phần còn thiếu của M7 (SKILL.md cho 11 role và 18 step, schema output, Sandbox/LLM/MCP client) được liệt kê ở D-M7.1 trong `docs/decisions.md`.

Biến `AIDLC_STUB_*` của worker chỉ dành cho stub:

| Biến | Ý nghĩa |
|---|---|
| `AIDLC_STUB_UNIT_COUNT` | số unit sinh ở 2.7 |
| `AIDLC_STUB_FAILURE_PLAN` | lỗi cố ý ở báo cáo 3.6, ví dụ `[{"step":"3.6","revision":0,"category":"CODE","unit":"unit-1"}]` |
| `AIDLC_STUB_STEP_DELAY` | chờ thêm ở mỗi bước, ví dụ `3s` |
