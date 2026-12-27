# Kế hoạch implement AIDLC

Nguồn: `Prompt-implement-AIDLC.md`, `requirement/De-xuat-he-thong-AIDLC.md`, `requirement/Tài liệu AIDLC - Phase 0 đến Phase 2.md`, `requirement/Tai-lieu-AIDLC-BDD-Flow.md`. Các điểm lệch giữa các nguồn và cách chọn: xem [decisions.md](decisions.md). Plan chi tiết đã duyệt (stage graph, luồng Construction, nội dung từng mốc): [implementation-plan.md](implementation-plan.md).

## Mapping thành phần trong tài liệu → module/package

| Thành phần (tài liệu) | Ở đâu trong repo | Mức độ |
|---|---|---|
| API Gateway (auth, rate limit, routing) | `gateway/` (Spring Cloud Gateway) | Đầy đủ |
| Backend: User / Org module | `backend/.../userorg` | Đầy đủ |
| Backend: Project module (giữ Temporal client) | `backend/.../project` | Đầy đủ |
| Backend: Connection module (OAuth, token trong vault) | `backend/.../connection` | Đầy đủ |
| Backend: Notification module (consume RabbitMQ) | `backend/.../notification` | Đầy đủ |
| Durable workflow engine: Requirement Gathering, Development | `worker/` (Temporal Java SDK) | Đầy đủ |
| Orchestrator (giai đoạn 0; điều phối LOCK / Cổng G / FIX ở Construction) | code trong `worker/` | Đầy đủ (code, không LLM) |
| Event bus | RabbitMQ, exchange `aidlc.events` | Đầy đủ |
| Confluence, Jira, GitHub | `libs/integrations` (thật + fake) | Đầy đủ |
| Signal/query/event dùng chung | `libs/contracts` | Đầy đủ |
| Secret vault, object storage | `libs/shared` (Vault + local, MinIO) | Đầy đủ |
| Agent runtime, Agent pool, Orchestrator agent, Sandbox, LLM gateway, Model, MCP | `libs/agent-contracts` (interface + `StubAgentRunner`), `skills/` | Chỉ skill + interface + stub |
| Infrastructure | `infra/docker-compose.yml` | Local dev |

## Các mốc

Mỗi mốc: `./gradlew build` xanh, dừng lại để người dùng verify, chỉ đi tiếp khi được đồng ý.

| Mốc | Nội dung | Trạng thái |
|---|---|---|
| M0 | Gradle multi-project, app khung (gateway/backend/worker), docker-compose hạ tầng, docs | xong |
| M1 | `libs/contracts`: event, workflow interface (signal/query), stage graph, report types | xong |
| M2 | Backend 4 module (Spring Modulith + Flyway/JPA), JWT, OAuth, webhook, SSE, test ranh giới; topology RabbitMQ + consumer idempotent + retry/DLQ phía Notification | xong |
| M3 | `libs/integrations`: Confluence/Jira/GitHub thật + fake, Git workspace (JGit), refresh token | xong |
| M4 | Temporal: Requirement Gathering 0.1–2.8 + chờ duyệt tài liệu; ObjectStore (S3/file); `AgentRunner` + stub tối thiểu; `skills/stage-graph.json` phần RG | xong |
| M5 | Temporal: Construction 3.1–3.6, LOCK, Cổng G, FIX, BLOCKED, PR + review; workflow con mỗi unit; `stage-graph.json` phần Construction; stub sinh output Construction + `failurePlan` | xong |
| M6 | RabbitMQ phía worker: activity publish event (publisher confirms, `messageId = eventId`), test e2e worker → notification. Phía consumer đã làm ở M2 (D-M2.10) | xong |
| M7 | `skills/` (11 role, 18 step SKILL.md, schema); SandboxClient / LlmGatewayClient / McpToolRegistry. `StubAgentRunner` và `failurePlan` đã có từ M5 (D-M5.16) | hoãn (D-M7.1) |
| M8 | Gateway: JWT, rate limit Redis, pre-signed URL | xong |
| M9 | Realtime SSE, `scripts/e2e.sh`, kill-worker test, README | xong, chờ verify |

## Giả định

- Một đội vận hành, chạy local bằng docker-compose; không làm Kubernetes manifest.
- Web app (giao diện) ngoài phạm vi; e2e dùng REST + curl.
- Agent chỉ là stub: không có LLM, sandbox, MCP thật. Code sản phẩm do agent sinh không được build thật ở 3.6; báo cáo 3.6 do stub sinh theo schema.
- Một job = một workflow Temporal (`workflowId = jobId`); mỗi unit ở Construction = một child workflow.
- Email chỉ là stub (ghi log); thông báo chính là in-app.
