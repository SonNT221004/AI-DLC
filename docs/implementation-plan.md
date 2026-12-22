# Plan implementation hệ thống AIDLC (Java)

> Plan đã duyệt ngày 22/12/2026, giữ nguyên như lúc duyệt. Tiến độ theo mốc ở [plan.md](plan.md). Các thay đổi phát sinh khi implement được ghi ở [decisions.md](decisions.md), ví dụ I5: object storage local dùng SeaweedFS thay MinIO.

## Context

`d:\AIDLC` hiện chỉ có tài liệu (chưa có code, chưa có git):
- `Prompt-implement-AIDLC.md`: phạm vi, stack (đánh dấu [CÓ THỂ ĐỔI]), tiêu chí hoàn thành.
- `requirement/De-xuat-he-thong-AIDLC.md` + `images/`: kiến trúc (gateway → backend modular monolith → Temporal 2 phase → RabbitMQ → Notification; Confluence/Jira/GitHub là external services).
- `requirement/Tài liệu AIDLC - Phase 0 đến Phase 2.md`: agent, ranh giới và 12 bước Requirement Gathering.
- `requirement/Tai-lieu-AIDLC-BDD-Flow.md` + `images/bdd-flow.png`: pha code (Construction) theo BDD, gồm 3.1 → 3.6, LOCK, FIX, Cổng G và con người duyệt. Pha này thay vòng `dev.implement` đơn giản trong prompt.

Mục tiêu: dựng hệ thống chạy được end-to-end với integrations fake + `StubAgentRunner`. Backend, Temporal, RabbitMQ và integrations làm đầy đủ. Phần agent chỉ làm tới mức skill, interface và stub.

**Đã chốt với user:**
- Hệ thống AIDLC viết bằng **Java** (thay TypeScript/NestJS của prompt). Ngôn ngữ code sản phẩm do bước 3.2 quyết định cho từng dự án; stub mặc định TypeScript/React.
- Requirement Gathering theo **12 bước** của tài liệu Phase 0–2. Development = **pha Construction BDD** (3.1–3.6).
- PR bị từ chối thì theo doc BDD: lỗi code quay về 3.5a, lỗi thiết kế/AC quay về 3.1 (khóa phiên bản mới). `abandon` → `needs_new_cycle`.
- Giữ **11 vai**. developer, quality, devsecops được bổ sung phần Construction, kèm alias `aidlc-dev-agent`, `aidlc-qa-agent`, `aidlc-security-agent`. Cùng một agent, mỗi phase một bộ trách nhiệm.
- Gateway là một service mỏng riêng.

## Tech stack

**1. Hệ thống AIDLC**

| Thành phần | Công nghệ |
|---|---|
| Ngôn ngữ / build | **Java 21**, **Gradle** multi-project (Kotlin DSL), `gradlew` |
| Backend modular monolith | **Spring Boot 3** + **Spring Modulith** (mỗi module một package top-level, chỉ lộ package `api`) |
| Gateway | **Spring Cloud Gateway**: JWT RS256 (`oauth2-resource-server`), `RequestRateLimiter` dùng Redis, routing |
| Workflow | **Temporal Java SDK** + `temporal-spring-boot-starter` (worker là một Spring Boot app riêng) |
| DB | **PostgreSQL**. **Flyway** cho migration: mỗi module một thư mục migration và một schema (`user_org`, `project`, `connection`, `notification`). Truy cập bằng **Spring Data JPA**, entity khai báo `@Table(schema=...)` |
| Event bus | **Spring AMQP** (RabbitMQ), publisher confirms, DLX |
| Cache / Secret / Storage | Redis (Spring Data Redis) / **Spring Vault** + bản local AES-GCM file / MinIO qua **AWS SDK v2 S3** (presigner) |
| Integrations | `RestClient` (Spring 6), **JGit** (push qua HTTPS) |
| Skills / schema | Markdown + front-matter YAML (Jackson YAML), JSON Schema (`networknt/json-schema-validator`), OpenAPI parse (`swagger-parser`) |
| Test | JUnit 5, AssertJ, **Temporal `TestWorkflowExtension`** (time-skipping) + `WorkflowReplayer`, **Testcontainers** (Postgres, RabbitMQ), **WireMock**, **ArchUnit**, `ApplicationModules.verify()` |
| Realtime | Spring MVC `SseEmitter` |
| Chạy local | docker-compose. Script e2e viết bằng bash + curl + jq |

**2. Code sản phẩm do agent sinh** (Construction): không cố định. Bước 3.2 chốt trong `nfr-requirements/tech-stack-decisions.md`; brownfield thì theo 0.2. Hệ thống chỉ đọc `be.language` và `fe.framework` (theo `tech-stack.schema.json`) để chọn lệnh build/test ở 3.6 và đưa vào context của 3.5a. Stub mặc định `typescript/node` + `react`, cấu hình qua `project.defaultTechStack`.

## Phase 1 – Requirement Gathering (stage graph)

| Bước | Lead | Tham gia (kiểu) | Điều kiện | Output |
|---|---|---|---|---|
| 0.1 / 0.2 / 0.3 | code | — | luôn chạy | thư mục, `audit/`, phân loại greenfield/brownfield + tech stack, `aidlc-state.md` |
| 1.1 Intent Capture | product | architect, knowledge (cung cấp); product-lead (reviewer) | luôn chạy | intent-statement, stakeholder-map |
| 1.2 Scope Definition | product | — | luôn chạy | scope-document, intent-backlog |
| 1.3 Rough Mockups | design | product (đối chiếu); product-lead (reviewer) | `project.hasUi` | wireframes, user-flow |
| 1.4 Approval and Handoff | product | product-lead (reviewer) | luôn chạy | initiative-brief, decision-log, phase-check-ideation |
| 2.1 Reverse Engineering | developer → architect | pipeline | `workspace.hasCode` | developer-scan + 9 file `codekb/` |
| 2.2 Practices Discovery | architect | quality, developer, devsecops (góp ý → `contributions/<agent>.md`) | cờ (mặc định bật); codekb chỉ khi có code | team-practices, discovered-rules, evidence |
| 2.3 Requirements Analysis | product | knowledge (cung cấp); product-lead (reviewer, **model khác**) | luôn chạy | requirements, `traceability.json` |
| 2.4 User Stories | product | design, developer, quality (góp ý) | cờ (mặc định bật) | stories, personas, contributions |
| 2.5 Refined Mockups | design | product (đối chiếu) | `project.hasUi` | mockups, interaction-spec, accessibility-checklist |
| 2.6 Domain Design | architect | platform, design, data (cung cấp) | `!project.modifyExistingOnly` | components, decisions |
| 2.7 Units Generation | architect | product (cung cấp); arch-reviewer (reviewer, **model khác**) | luôn chạy | unit-of-work, `unit-of-work-dependency` (+json), story-map |
| 2.8 Contract Design | architect | platform (cung cấp) | `!(units.count==1 && !hasPublicApi)` | contract-summary, phase-check-inception |

Điều kiện viết bằng biểu thức kiểu JSON-logic (`var`, `and/or/not/==`), evaluator Java thuần, tất định. Cuối phase: upsert Confluence, tạo Epic và mỗi unit một Jira task (idempotency key `jobId+unitId`), publish `requirement_gathering.completed`. Sau đó chờ duyệt tài liệu.

## Phase 2 – Construction (BDD)

Orchestrator-agent trong doc BDD (fork/join, LOCK, Cổng G, phân loại lỗi, đếm retry) được làm bằng code trong workflow/activity. Chỉ các bước có Lead là agent mới gọi `runAgentStep`.

**Theo từng unit**: child workflow `UnitPipelineWorkflow`. Unit chạy song song khi các unit phụ thuộc trong DAG đã xong, giới hạn `maxParallelUnits`.
1. **Fork** (`Async.function` + `Promise.allOf`): nhánh A chạy 3.1 Thiết kế & Kịch bản BDD (architect; dev, qa). Nhánh B chạy 3.2 NFR (architect; security, qa), rồi 3.3 Thiết kế NFR. 3.1/3.2/3.3 bật bằng cờ, mặc định bật. 3.1 luôn ra `.feature` + `baseline-check.json`.
2. **LOCK** (`lockUnitVersion`):
   - Kiểm tra schema/parse của output 3.1–3.3.
   - Đối chiếu chéo Contract ↔ AC ↔ NFR: mỗi AC có scenario, mỗi endpoint được AC tham chiếu, ngưỡng không mâu thuẫn.
   - Ghi `version-lock.json` (version + sha256 từng file), cập nhật `aidlc-state.md`/`audit.md`.
   - Lock lên v2 thì đánh dấu stale kết quả 3.5/3.6 cũ.
3. **Fork** 3.5a Fullstack (dev, subagent) ‖ 3.5b Kiểm thử song song (qa; security), mỗi nhánh một workspace riêng. `assertNoWritesOutsideScope` chặn 3.5b ghi vào `backend/`, `frontend/`.
4. Commit vào branch `aidlc/<jobId>`, chuyển trạng thái Jira task.

**Một lần sau khi đủ unit:**
5. **3.6** (qa; security): ra summary, `bdd-qa-report.json`, `coverage-report.json`, `security-sast-sca-report.json`, mỗi file có `commit_sha`.
6. **Cổng G** (`evaluateQualityGate`): đạt khi mọi báo cáo cùng `commit_sha` = HEAD, đủ test bắt buộc, coverage ≥ `qa-thresholds`, 0 lỗi security/authz nghiêm trọng.
7. **FIX** (`triageDefects`), khi G không đạt:
   - Route theo category: `code|security` → 3.5a, `test_step|test_data` → 3.5b, `ac|contract` → 3.1 + LOCK v2, `runner|db` → 3.5a + 3.5b.
   - Ghi `defect-triage.json`, đếm theo khóa lỗi.
   - Quá **3 lượt** → `BLOCKED`: publish `job.blocked`, `Workflow.await` signal `resolveBlocked(action: retry|reroute|abort, route, guidance)`.
8. G đạt thì push và mở/cập nhật **một PR** cho job, publish `development.completed`.
9. **Con người duyệt**: signal `reviewResult(decision: approved|changes_requested|abandon, route: code|design, comment)`, đến từ GitHub webhook (merged → approved; review changes_requested → route theo label `aidlc:design-change`, mặc định code; closed không merge → abandon) hoặc từ `POST /jobs/{id}/review`.
   - approved: `human-signoff.md` + tag, job `completed`.
   - code: về 3.5a, rồi 3.6 → G, cập nhật cùng PR.
   - design: về 3.1 + LOCK v2.
   - abandon: `needs_new_cycle`.

**Ánh xạ tên input** khai báo trong `stage-graph.json`: `user-stories.md` → `stories.md`, `ui-wireframes.md` → `wireframes.md`/`mockups.md`, `execution-plan.md` → `unit-of-work-dependency.md`.

## Ghi vào `docs/decisions.md`
1. Stack chuyển sang Java 21 / Spring Boot 3 / Spring Modulith / Temporal Java SDK / Flyway + JPA / Gradle. Prompt cho phép đổi.
2. 12 bước RG theo doc mới. Tiêu chí đổi thành 12 bước RG + 6 bước Construction (3.1, 3.2, 3.3, 3.5a, 3.5b, 3.6).
3. Giữ 2 điểm con người duyệt; các cổng phụ trong doc Phase 0–2 do reviewer agent đảm nhận.
4. Thứ tự unit lấy từ DAG 2.7, vì không còn Delivery Planning.
5. Bước CONDITIONAL không nêu điều kiện (2.2, 2.4, 3.1–3.3) làm thành cờ, mặc định bật.
6. Orchestrator-agent ở Construction làm bằng code.
7. Duyệt cuối = review PR; từ chối thì route về 3.5a/3.1 (khác quyết định 4 của prompt, theo lựa chọn của user); `abandon` → `needs_new_cycle`.
8. Một PR/job, mỗi unit một commit. Thêm event `job.blocked`.
9. Alias tên agent Construction vào 3 vai sẵn có; ánh xạ tên file input.
10. Ngôn ngữ code sản phẩm do 3.2 quyết định (brownfield theo 0.2).
11. Chặn truy vấn chéo schema bằng Spring Modulith + ArchUnit + test quét `@Table(schema)` và SQL native. Không tách DB role theo module, vì một DataSource dùng chung; khi tách service thì tách sau.

## Cấu trúc repo (Gradle multi-project)

```
settings.gradle.kts, build.gradle.kts, gradle/libs.versions.toml
gateway/                     Spring Cloud Gateway
backend/src/main/java/com/aidlc/backend/
  userorg/  project/  connection/  notification/     mỗi module: api/ (public), internal/ (package-private)
backend/src/main/resources/db/migration/{user_org,project,connection,notification}/
worker/src/main/java/com/aidlc/worker/
  workflow/  AidlcJobWorkflowImpl, RequirementGatheringFlow, ConstructionFlow, UnitPipelineWorkflowImpl
  activity/  Workspace, Agent, Confluence, Jira, GitHub, Events, Lock, Gate, Triage
  stagegraph/ StageGraphLoader, ConditionEvaluator, UnitDag        (thuần, tất định)
libs/contracts/              DTO + event record, @WorkflowInterface AidlcJobWorkflow (signal/query), report types
libs/integrations/           confluence|jira|github: interface + http (RestClient/JGit) + fake in-memory
libs/agent-contracts/        AgentRunner, SandboxClient, LlmGatewayClient, McpToolRegistry, StubAgentRunner
libs/shared/                 SecretStore (Vault + local), ObjectStore (MinIO), config
skills/  README.md, stage-graph.json, roles/<11>/SKILL.md, steps/<id>-<slug>/SKILL.md (+schema/)
infra/docker-compose.yml, scripts/{e2e.sh,kill-worker-test.sh}, docs/{plan,decisions}.md, README.md
```

Interface `AidlcJobWorkflow` nằm trong `libs/contracts`, nên module `project` dùng typed stub (`WorkflowClient.newWorkflowStub`) mà không phụ thuộc vào `worker`.

## Cách làm việc theo mốc (bắt buộc)

- Làm **từng mốc một** theo thứ tự M0 → M9.
- Khi xong một mốc: chạy `./gradlew build` (và các script của mốc đó nếu có), sửa đến khi xanh, rồi **DỪNG LẠI** và báo cáo cho user:
  - Đã làm gì, file/thư mục chính.
  - Kết quả build/test (output thật, không tóm tắt sai).
  - Cách user tự verify (lệnh cụ thể, URL như Temporal UI hay RabbitMQ management).
  - Quyết định mới đã ghi vào `docs/decisions.md`.
- **Chỉ bắt đầu mốc tiếp theo khi user đồng ý rõ ràng.** Nếu user yêu cầu sửa thì sửa trong mốc hiện tại, rồi dừng lại để verify tiếp.
- Không commit, không push khi user chưa yêu cầu.
- Mục "Cách làm việc" của prompt ghi "làm tiếp, không chờ duyệt". Quy tắc dừng ở cuối mốc này **thay thế** điều đó. Trong một mốc, các điểm chưa rõ vẫn chọn phương án đơn giản rồi ghi vào `docs/decisions.md`, không dừng giữa chừng để hỏi.

## Các mốc

**M0. Khung + hạ tầng**
- Gradle multi-project, version catalog, Spotless (tùy chọn).
- docker-compose: postgres (init 4 schema), temporal + UI, rabbitmq, redis, minio, vault dev, gateway, backend, worker (Dockerfile dùng Jib hoặc multi-stage).
- `docs/plan.md`, `docs/decisions.md`.

**M1. `libs/contracts`**
- Record `AidlcEvent(eventId, projectId, jobId, orgId, links, occurredAt)` và routing keys.
- `AidlcJobWorkflow`:
  - `@WorkflowMethod run(JobInput)`.
  - `@SignalMethod`: `approveDocuments`, `requestDocumentChanges`, `cancel`, `reviewResult`, `resolveBlocked`.
  - `@QueryMethod getStatus()` trả phase, currentStep, units, gate, outputs, links, state.
- Kiểu cho stage graph, report, defect triage.

**M2. Backend (Spring Boot + Modulith)**
- *userorg*: org, user, membership, role (admin/member/reviewer), quota. Phát JWT RS256 bằng private key; backend và gateway verify bằng public key.
- *connection*: OAuth 2.0 authorize/callback cho Atlassian và GitHub App (có provider fake). Token lưu trong `SecretStore`, DB chỉ giữ `secret_ref`, không có scope merge. `ConnectionApi.getCredentials(orgId, provider)`.
- *project*: project, job, document_version, job_history. Module duy nhất giữ `WorkflowClient` (`workflowId = jobId`, `WorkflowIdReusePolicy` chống chạy trùng).
  - Webhook GitHub (HMAC `X-Hub-Signature-256`) map sang `reviewResult`.
  - Endpoint approve/changes/review/resolve-blocked/cancel.
  - SSE (`SseEmitter`) gộp query poll và event.
- *notification*: `@RabbitListener`, bảng `processed_message` insert trong cùng `@Transactional` với notification. `NotificationChannel` (in-app + email stub). Xử lý `job.blocked`.
- Ranh giới: test `ApplicationModules.of(...).verify()` + ArchUnit (JPA repository/entity không dùng xuyên module; mỗi `@Table.schema` khớp module) + test quét chuỗi SQL native.

**M3. `libs/integrations`**
- `ConfluenceClient` (getPage, upsertPage theo key), `JiraClient` (upsertEpic/Task theo idempotency key, transition), `GitHubClient` (branch, commit/push qua JGit, tạo/cập nhật PR, tag, verify webhook).
- Bản thật + fake in-memory; fake GitHub phát được webhook. Chọn qua `aidlc.integrations.mode=fake|real`. Test bằng WireMock.

**M4. Temporal – Requirement Gathering + chờ duyệt**
- Stage graph được nạp qua activity lúc bắt đầu, nên giá trị nằm trong history, giữ được tính tất định. Giai đoạn 0 là code thuần. `runAgentStep` cho 1.1–2.8.
- Mỗi activity có `ActivityOptions` riêng (`RetryOptions`, `StartToCloseTimeout`).
- Chờ duyệt: `Workflow.await(timeout, cond)` trong vòng lặp nhắc lại + timeout tổng. `requestDocumentChanges` chạy lại bước bị ảnh hưởng và downstream, upsert idempotent.
- `cancel`: `CancellationScope`, dọn dẹp bằng `Workflow.newDetachedCancellationScope`.

**M5. Temporal – Construction**
- `ConstructionFlow` lập lịch unit theo DAG, chạy child `UnitPipelineWorkflow` (`ParentClosePolicy.TERMINATE`). Sau đó 3.6 → G → FIX loop → PR → chờ `reviewResult`.
- Activity code `lockUnitVersion`, `evaluateQualityGate`, `triageDefects`, `assertNoWritesOutsideScope` có unit test thuần.
- Test (`TestWorkflowExtension`, time-skipping):
  - Thành công, góp ý rồi duyệt, hủy giữa chừng, activity lỗi rồi retry.
  - Worker restart (shutdown worker, tạo worker mới, job chạy tiếp) + `WorkflowReplayer` trên history đã export.
  - G fail → 3.5a → pass; lỗi contract → 3.1 + LOCK v2; quá 3 lượt → BLOCKED → resolve.
  - Review changes_requested (code/design); abandon; 2 unit phụ thuộc chạy đúng thứ tự.

**M6. RabbitMQ**
- `TopicExchange aidlc.events`, queue `notification.events`.
- Retry qua queue TTL + DLX, giới hạn theo `x-death` count (vd. 5), hết thì vào `notification.events.dlq`.
- Publisher confirms, `messageId = eventId`.
- Test Testcontainers: gửi trùng một message → 1 notification.

**M7. Skills + agent-contracts**
- `skills/README.md`: 4 kiểu tương tác, quy ước contributions, workspace riêng cho 3.5a/3.5b.
- 11 `roles/*/SKILL.md`. developer, quality, devsecops thêm mục Construction và `aliases`.
- 18 `steps/*/SKILL.md`: 12 RG + `3.1-bdd-design`, `3.2-nfr-requirements`, `3.3-nfr-design`, `3.5a-fullstack-dev`, `3.5b-parallel-test`, `3.6-build-integrate-qa`. Front-matter thêm `scope: per-unit|once`.
- Schema: traceability, unit-of-work-dependency, phase-check, baseline-check, version-lock, tech-stack, bdd-qa-report, coverage-report, security-sast-sca-report, defect-triage, mock-fixtures.
- `stage-graph.json` có 2 phase + input aliases. Test: graph ↔ SKILL.md ↔ schema khớp nhau.
- `StubAgentRunner`: placeholder Markdown/JSON hợp lệ schema; `commit_sha` lấy từ context. `aidlc.stub.failurePlan` (JSON: lượt n của bước X trả lỗi category Y) để chạy được vòng FIX. `TODO(agent-runtime)` chỉ đặt ở đây.

**M8. Gateway**
- Spring Cloud Gateway: JWT, rate limit Redis, route `/api/**` → backend. Webhook đi thẳng vào backend (backend tự verify chữ ký). Pre-signed URL MinIO.

**M9. Realtime + e2e + README**
- SSE hoàn chỉnh.
- `scripts/e2e.sh`: org/user → kết nối fake → project (2 unit) → ý định → RG → notification → góp ý → duyệt → Construction (stub ép 3.6 fail category `code` lần đầu → FIX → pass) → PR fake → webhook changes_requested → 3.5a → PR cập nhật → webhook merged → `completed` + signoff + tag.
- `scripts/kill-worker-test.sh`: kill worker giữa Construction rồi bật lại, job chạy tiếp.
- README: chạy local, cấu hình thật, chỗ thay `StubAgentRunner` (bean `AgentRunner` trong `worker/.../config/AgentRunnerConfig.java`).

## Verification
1. `./gradlew build`: unit test (LOCK/G/triage/DAG/conditions), workflow test time-skipping, Modulith + ArchUnit, test skills/graph, Testcontainers.
2. `docker compose -f infra/docker-compose.yml up -d` → `bash scripts/e2e.sh` tới `completed`. Temporal UI (localhost:8233) thấy workflow cha + child từng unit.
3. `bash scripts/kill-worker-test.sh`: job chạy tiếp đúng bước.
4. RabbitMQ gửi trùng → 1 notification.
5. Đủ 11 role, 18 step SKILL.md, `stage-graph.json` khớp các bảng.
