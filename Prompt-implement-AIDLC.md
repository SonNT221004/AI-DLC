# Prompt: Implement hệ thống AIDLC

> Cách dùng: đính kèm file `De-xuat-he-thong-AIDLC.md` (và thư mục `images/`) cùng prompt này. Các chỗ đánh dấu **[CÓ THỂ ĐỔI]** là mặc định, sửa trước khi gửi nếu đội dùng stack khác.

---

## Vai trò và mục tiêu

Bạn là senior backend engineer. Hãy đọc kỹ tài liệu đính kèm `De-xuat-he-thong-AIDLC.md` (đọc cả các sơ đồ trong `images/`), sau đó implement hệ thống theo đúng kiến trúc trong tài liệu, với phạm vi như sau:

| Phần | Mức độ |
|---|---|
| API Gateway, Backend (modular monolith: User/Org, Project, Connection, Notification) | **Triển khai đầy đủ**, chạy được, có test |
| Durable workflow (Temporal): workflow, activity, signal, query, retry, timer chờ duyệt | **Triển khai đầy đủ**, chạy được, có test |
| Event bus (RabbitMQ): publish cuối phase, consumer ở Notification | **Triển khai đầy đủ** |
| Tích hợp Confluence, Jira, GitHub (phần tất định, gọi REST) | **Triển khai đầy đủ**, có bản fake để chạy local |
| Agent runtime, Agent pool, Orchestrator agent, Sandbox, LLM gateway, Model self-host, MCP server | **Chỉ dựng đến mức skill**: định nghĩa skill + interface + stub. **Không** viết vòng lặp agent, không gọi LLM, không dựng sandbox thật |

Tài liệu là nguồn sự thật. Khi tài liệu chưa rõ hoặc tự mâu thuẫn, dùng các quyết định ở mục "Quyết định cho điểm chưa rõ" bên dưới; điểm nào vẫn chưa được nêu thì chọn phương án đơn giản nhất, ghi vào `docs/decisions.md` và tiếp tục, không dừng lại hỏi.

## Tech stack [CÓ THỂ ĐỔI]

- Ngôn ngữ: **TypeScript (Node.js 20)**
- Backend: **NestJS**, mỗi module là một Nest module, chỉ gọi nhau qua interface được export
- Workflow: **Temporal TypeScript SDK**
- Database: **PostgreSQL**, mỗi module một schema (`user_org`, `project`, `connection`, `notification`); migration bằng **Prisma** hoặc **TypeORM** (chọn một, nhất quán)
- Event bus: **RabbitMQ** (amqplib)
- Cache: **Redis**; Secret vault: interface `SecretStore` với bản **HashiCorp Vault** và bản local (file mã hóa / env) cho dev
- Object storage: **MinIO** (S3 API), pre-signed URL cho file lớn
- API Gateway: **[CÓ THỂ ĐỔI]** Kong / Envoy cấu hình khai báo, hoặc một service Nest mỏng làm gateway (auth JWT, rate limit, routing)
- Chạy local: **docker-compose** gồm Postgres, Temporal (+ UI), RabbitMQ, Redis, MinIO, Vault dev, gateway, backend, worker

## Những gì phải triển khai đầy đủ

### 1. API Gateway
- Cửa vào duy nhất, REST. Xác thực JWT tại gateway, rate limit, routing tới backend.
- Backend tự verify JWT (public key), không gọi lại module User cho mỗi request.

### 2. Backend – modular monolith (một deployment)
- **User / Org module**: org, user, thành viên, phân quyền (role: admin, member, reviewer). Mọi dữ liệu nghiệp vụ gắn `org_id`; có hạn mức (quota) theo org làm chỗ để sau này nối usage metering.
- **Project module**: dự án, job (một lần chạy AIDLC), phiên bản tài liệu, lịch sử. Là **module duy nhất giữ Temporal client**:
  - Start workflow với `workflowId = job id` (chống chạy trùng).
  - Gửi signal: `approveDocuments`, `requestDocumentChanges(feedback)`, `cancel`, `prResult(merged | rejected, comment)`.
  - Query trạng thái: phase hiện tại, bước đang chạy, danh sách đầu ra, link Confluence/Jira/GitHub.
- **Connection module**: luồng OAuth 2.0 tới Confluence, Jira (Atlassian) và GitHub (GitHub App hoặc OAuth App). Token lưu trong `SecretStore`, DB chỉ giữ tham chiếu. Quyền tối thiểu; **không cấp quyền merge PR**.
- **Notification module**: consume event từ RabbitMQ, xử lý **idempotent** (bảng processed_message theo message id), tạo thông báo cho người duyệt; kênh gửi qua interface (in-app + email stub).
- Ranh giới module: không truy vấn chéo schema; cần dữ liệu module khác thì gọi interface hoặc nhận event. Thêm một test/lint rule để chặn import chéo module ngoài interface công khai.
- Endpoint tiến độ realtime cho web app (SSE hoặc WebSocket) đọc từ Temporal query + event.

### 3. Temporal
- Workflow `aidlcJobWorkflow` gồm 2 phase: **Requirement Gathering** và **Development**, đúng sơ đồ trong tài liệu.
- Code workflow phải tất định; mọi I/O (gọi Confluence/Jira/GitHub, gọi agent, publish event) nằm trong activity, có retry policy và timeout rõ ràng.
- **Requirement Gathering**: chạy các bước 0.1 → 2.9 theo thứ tự trong mục "Danh sách bước" bên dưới. Thứ tự và điều kiện bỏ qua bước (1.4 chỉ khi nhiều team; 2.1 và phần codekb của 2.2 chỉ khi dự án đã có code) được khai báo dạng dữ liệu (stage graph), để thêm/bỏ bước không phải sửa code workflow.
  - Giai đoạn 0 (0.1, 0.2, 0.3) là **code thuần** trong activity, không dùng agent.
  - Các bước còn lại gọi activity `runAgentStep(stepId, inputs)` → đi qua interface `AgentRunner` (xem phần agent).
  - Cuối phase: đẩy tài liệu lên Confluence, tạo epic + task trên Jira, rồi activity cuối publish `requirement_gathering.completed`.
- **Chờ duyệt tài liệu**: workflow chờ signal (có timer nhắc lại và timeout cấu hình được). `requestDocumentChanges` → chạy lại các bước bị ảnh hưởng với feedback, cập nhật trang Confluence và task Jira một cách idempotent (không tạo trùng). `approveDocuments` → sang Development.
- **Development**: lấy lần lượt từng task Jira, gọi `runAgentStep('dev.implement', task)`, giới hạn số vòng code–test (cấu hình được), tạo branch, push, mở Pull Request trên GitHub, cập nhật trạng thái task Jira. Cuối phase publish `development.completed`.
- **Chờ kết quả PR**: GitHub webhook (endpoint ở backend, verify chữ ký) → Project module gửi signal `prResult`. Merged → kết thúc job. Rejected → kết thúc job ở trạng thái `needs_new_cycle` để người dùng bắt đầu cycle mới.
- `cancel` hủy sạch ở mọi thời điểm.
- Test bằng Temporal `TestWorkflowEnvironment` (time-skipping) cho: luồng thành công, góp ý rồi duyệt, hủy giữa chừng, activity lỗi rồi retry, worker restart giữa chừng.

### 4. RabbitMQ
- Exchange `aidlc.events` (topic), routing key `requirement_gathering.completed`, `development.completed`, thêm `job.failed`.
- Payload: `eventId`, `projectId`, `jobId`, `orgId`, link tài liệu/PR, `occurredAt`.
- Queue của Notification có dead-letter queue và retry có giới hạn.

### 5. Tích hợp external services
- Client REST cho Confluence (tạo/cập nhật trang, đọc tài liệu đầu vào), Jira (epic, task, chuyển trạng thái), GitHub (branch, commit qua Git over HTTPS, PR, webhook).
- Mỗi client có bản **fake in-memory** để chạy local và test mà không cần tài khoản thật; chọn bản thật/fake bằng cấu hình.

## Phần agent: chỉ dựng đến mức skill

Không implement vòng lặp agent, không gọi model, không dựng sandbox hay MCP server thật. Chỉ làm:

1. **Interface** (trong `packages/agent-contracts`):
   - `AgentRunner.runStep(stepId, inputs, context) → { outputs: {path, content}[], status }`
   - `SandboxClient` (exec API), `LlmGatewayClient` (OpenAI-compatible), `McpToolRegistry`: chỉ khai báo type.
2. **Stub** `StubAgentRunner`: đọc skill của bước, trả về file Markdown giữ chỗ đúng tên đầu ra, có front-matter ghi bước, Lead, input đã nhận. Đủ để workflow chạy hết từ đầu tới cuối.
3. **Skill** trong thư mục `skills/`:
   - `skills/roles/<role>/SKILL.md` cho từng vai: product, architect, design, developer, quality, platform, devsecops, data, knowledge, product-lead (reviewer), arch-reviewer (reviewer). Gồm: mô tả vai, trách nhiệm, giới hạn quyền, tool MCP dự kiến dùng.
   - `skills/steps/<id>-<slug>/SKILL.md` cho mỗi bước 1.1 → 2.9 và cho `dev.implement`. Mỗi skill gồm front-matter (`id`, `name`, `lead`, `participants`, `interaction`, `inputs`, `outputs`, `condition`, `reviewer_model_must_differ`) và phần thân: mục tiêu, các bước làm, cấu trúc từng file đầu ra (heading bắt buộc), tiêu chí đạt, cách tương tác với từng agent tham gia.
   - `skills/steps/<…>/schema/*.json`: JSON schema cho đầu ra có cấu trúc (ví dụ `traceability.json`, `unit-of-work-dependency`), vì model self-host cần ép output theo schema.
   - Một file `skills/stage-graph.json` mô tả thứ tự bước, điều kiện chạy, input/output; workflow đọc file này.
4. Bốn kiểu tương tác giữa agent trong tài liệu (cung cấp bối cảnh, góp ý bản nháp, đối chiếu, reviewer chấm) được mô tả trong `skills/README.md` và tham chiếu từ từng skill.

## Danh sách bước Requirement Gathering

Phần này lấy từ phụ lục của bản gốc (đã bỏ khỏi file đính kèm), dùng để viết `stage-graph.json` và các skill.

**Giai đoạn 0 – Khởi tạo workspace (code, không agent)**

| Bước | Input | Output |
|---|---|---|
| 0.1 Workspace Scaffold | không có | khung thư mục, `audit/` |
| 0.2 Workspace Detection | quét manifest, cấu hình framework, `.gitmodules` | phân loại greenfield/brownfield, tech stack |
| 0.3 State Initialization | phân loại từ 0.2, scope, `stage-graph.json`, `scope-grid.json` | `aidlc-state.md` |

**Giai đoạn 1 – Ideation**

| Bước | Lead | Tham gia (kiểu tương tác) | Input | Output |
|---|---|---|---|---|
| 1.1 Intent Capture | product | architect: bối cảnh kỹ thuật (cung cấp); knowledge: thuật ngữ, quy định nội bộ (cung cấp); product-lead: review bản nháp 1 lượt (reviewer) | mô tả dự án, tài liệu chỉ định, `record/`, `memory/` | `intent-statement.md`, `stakeholder-map.md` |
| 1.2 Feasibility | architect | platform: đọc nháp, góp ý (góp ý); devsecops: bảo mật, tuân thủ (góp ý) | `intent-statement.md` | `feasibility-assessment.md`, `constraint-register.md`, `raid-log.md` |
| 1.3 Scope Definition | product | — | `intent-statement.md`, `feasibility-assessment.md`, `constraint-register.md` | `scope-document.md`, `intent-backlog.md` |
| 1.4 Team Formation *(chỉ khi nhiều team)* | product | — | `scope-document.md`, `intent-backlog.md`, `feasibility-assessment.md` | `team-assessment.md`, `skill-matrix.md`, `mob-composition.md` |
| 1.5 Rough Mockups | design | product: kiểm tra theo intent (đối chiếu); product-lead: review tư vấn (reviewer) | `intent-statement.md`, `scope-document.md`, `intent-backlog.md` | `wireframes.md`, `user-flow.md` |
| 1.6 Approval and Handoff | product | product-lead: kiểm tra đủ chưa (reviewer) | toàn bộ file 1.1–1.5 | `initiative-brief.md`, `decision-log.md` |

**Giai đoạn 2 – Inception**

| Bước | Lead | Tham gia (kiểu tương tác) | Input | Output |
|---|---|---|---|---|
| 2.1 Reverse Engineering *(chỉ khi có code)* | developer | architect: nhận `developer-scan.md` | `aidlc-state.md`, mã nguồn hiện có | 9 file trong `codekb/` |
| 2.2 Practices Discovery | architect | quality, developer, devsecops: đọc nháp, ghi contribution riêng (góp ý) | `aidlc-state.md`, `memory/` (org, team, project), `branching-strategies.md`, codekb (nếu có code) | `team-practices.md`, `discovered-rules.md`, `evidence.md` |
| 2.3 Requirements Analysis | product | knowledge: quy định, thuật ngữ (cung cấp); product-lead: chấm requirements, **model khác** (reviewer) | mô tả dự án, intent và scope từ Ideation, team practices, codekb | `requirements.md`, `traceability.json` |
| 2.4 User Stories | product | design, developer, quality: đọc nháp, ghi contribution riêng (góp ý) | `requirements.md`, codekb (nếu có) | `stories.md`, `personas.md` |
| 2.5 Refined Mockups | design | product: đối chiếu với `stories.md` (đối chiếu) | wireframes (1.5), `stories.md`, `requirements.md`, quy tắc thiết kế | `mockups.md`, `interaction-spec.md`, `accessibility-checklist.md` |
| 2.6 Domain Design | architect | platform: ràng buộc nền tảng, dịch vụ; design: cấu trúc thành phần UI; data: mô hình dữ liệu, quyền riêng tư (cung cấp) | `requirements.md`, `stories.md`, `architecture.md`, `component-inventory.md` | `components.md`, `decisions.md` |
| 2.7 Units Generation | architect | product: khả thi, ưu tiên (cung cấp); arch-reviewer: chấm cách chia unit, **model khác** (reviewer) | `components.md`, `decisions.md`, `requirements.md`, `stories.md`, `mockups.md` | `unit-of-work.md`, `unit-of-work-dependency.md`, `unit-of-work-story-map.md` |
| 2.8 Contract Design | architect | platform: ràng buộc nền tảng (cung cấp) | `unit-of-work.md`, `unit-of-work-dependency.md`, `components.md`, `requirements.md` | `contract-summary.md` |
| 2.9 Delivery Planning | product | architect: đối chiếu thứ tự Bolt với DAG (đối chiếu) | `requirements.md`, `stories.md`, domain design, units, `contract-summary.md`, `memory/` | `bolt-plan.md`, `team-allocation.md`, `risk-and-sequencing-rationale.md` |

## Quyết định cho điểm chưa rõ

1. **Thứ tự bước do Temporal workflow quyết định** (đọc từ `stage-graph.json`). "Orchestrator" ở giai đoạn 0 là code. Orchestrator agent trong agent runtime chỉ chia việc *bên trong* một bước, nên ở phạm vi này chỉ có interface.
2. **Góp ý tài liệu**: theo phần chữ của tài liệu (agent sửa theo góp ý rồi đẩy lại), không quay về bước nhập ý định. Người dùng góp ý trên web app, qua signal `requestDocumentChanges`.
3. **Jira task tạo ở cuối Requirement Gathering** như tài liệu. Khi có vòng sửa, cập nhật task đã có theo khóa idempotency (job id + unit id), không tạo trùng.
4. **Kết quả PR** về hệ thống qua GitHub webhook → signal. Bị từ chối → job kết thúc, người dùng bắt đầu cycle mới.
5. Thêm event `job.failed` để Notification báo khi job lỗi.

## Cấu trúc repo gợi ý [CÓ THỂ ĐỔI]

```
apps/
  gateway/            # API Gateway
  backend/            # Nest modular monolith
    src/modules/{user-org,project,connection,notification}/
  worker/             # Temporal worker: workflows + activities
packages/
  contracts/          # DTO, event schema, signal/query types dùng chung
  integrations/       # Confluence, Jira, GitHub client + fake
  agent-contracts/    # AgentRunner, SandboxClient, LlmGatewayClient, McpToolRegistry + StubAgentRunner
skills/
  README.md
  stage-graph.json
  roles/<role>/SKILL.md
  steps/<id>-<slug>/SKILL.md (+ schema/)
infra/docker-compose.yml
docs/decisions.md
```

## Cách làm việc

1. Đọc toàn bộ tài liệu, rồi viết `docs/plan.md`: các mốc, mapping thành phần trong tài liệu → module/package, danh sách giả định. Làm tiếp, không chờ duyệt.
2. Làm theo thứ tự: hạ tầng docker-compose → contracts → backend modules → integrations (fake trước) → Temporal workflow + activity → RabbitMQ → skills + stage-graph → gateway → realtime progress.
3. Sau mỗi mốc: build, chạy test, sửa đến khi xanh rồi mới sang mốc sau.
4. Không để TODO trong phần phải triển khai đầy đủ. TODO chỉ được phép trong phần agent, kèm ghi chú phần nào sẽ thay stub.

## Tiêu chí hoàn thành

- `docker compose up` dựng toàn bộ hệ thống; một script `scripts/e2e.sh` chạy với integrations fake và `StubAgentRunner`: tạo org/user → kết nối (fake) → tạo project → nhập ý định → workflow chạy hết 0.1–2.9 → nhận thông báo → góp ý một lần → duyệt → Development mở PR (fake) → webhook merged → job `completed`. Có thể xem toàn bộ trong Temporal UI.
- Kill worker giữa chừng rồi khởi động lại: job chạy tiếp từ đúng bước đang dở.
- Gửi trùng một message RabbitMQ: chỉ một thông báo được tạo.
- Không module nào truy vấn schema của module khác (có test chặn).
- Có đủ SKILL.md cho 11 vai, 15 bước agent (1.1–2.9) và `dev.implement`; `stage-graph.json` khớp bảng ở trên.
- `README.md` hướng dẫn chạy local, cấu hình kết nối thật cho Confluence/Jira/GitHub, và chỉ rõ chỗ cần thay `StubAgentRunner` khi làm phần agent.
