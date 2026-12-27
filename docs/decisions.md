# Quyết định cho các điểm chưa rõ

Các nguồn: prompt (`Prompt-implement-AIDLC.md`), đề xuất kiến trúc (`De-xuat-he-thong-AIDLC.md`), tài liệu Phase 0–2, tài liệu BDD Flow. Mỗi mục ghi: vấn đề, quyết định, lý do.

## Từ prompt (giữ nguyên)

- **P1.** Thứ tự bước do Temporal workflow quyết định (đọc từ `stage-graph.json`). Orchestrator ở giai đoạn 0 là code.
- **P2.** Góp ý tài liệu: agent sửa theo góp ý rồi đẩy lại, không quay về bước nhập ý định. Góp ý gửi qua signal `requestDocumentChanges`.
- **P3.** Jira task tạo ở cuối Requirement Gathering; vòng sửa cập nhật task đã có theo khóa idempotency (job id + unit id).
- **P4.** Kết quả PR về qua GitHub webhook → signal. *(Phần "bị từ chối → kết thúc job" được thay bằng D7.)*
- **P5.** Có event `job.failed`.

## Đã chốt với người dùng

- **D1. Stack Java.** Prompt gợi ý TypeScript/NestJS (đánh dấu có thể đổi). Dùng Java 21, Spring Boot 3, Spring Modulith, Temporal Java SDK, Flyway + Spring Data JPA, Spring AMQP, Spring Cloud Gateway, Gradle. Lý do: người dùng chọn.
- **D2. 12 bước Requirement Gathering.** Prompt liệt kê 1.1–1.6, 2.1–2.9 (15 bước agent). Tài liệu Phase 0–2 (mới hơn) bỏ Feasibility, Team Formation, Delivery Planning, còn 1.1–1.4, 2.1–2.8 (12 bước). Dùng bản 12 bước. Tiêu chí hoàn thành đổi thành: 12 bước RG + 6 bước Construction (3.1, 3.2, 3.3, 3.5a, 3.5b, 3.6).
- **D3. Development = pha Construction BDD** theo `Tai-lieu-AIDLC-BDD-Flow.md` (3.1–3.6, LOCK, Cổng G, FIX, con người duyệt), thay cho vòng `dev.implement` đơn giản trong prompt.
- **D7. PR bị từ chối.** Theo tài liệu BDD: yêu cầu sửa code → quay về 3.5a; yêu cầu đổi thiết kế/AC → quay về 3.1 và khóa phiên bản mới; cập nhật cùng PR. Thêm lựa chọn `abandon` → job kết thúc ở `needs_new_cycle`.
- **D9. Vai agent.** Giữ 11 vai. `developer`, `quality`, `devsecops` thêm phần Construction và alias `aidlc-dev-agent`, `aidlc-qa-agent`, `aidlc-security-agent` (tài liệu BDD tự ánh xạ các tên này về cùng vai).
- **D10. Ngôn ngữ code sản phẩm** (do agent sinh) không cố định: bước 3.2 chốt trong `tech-stack-decisions.md`; brownfield theo kết quả 0.2. Stub mặc định `typescript/node` + `react`.

## Tự chọn (phương án đơn giản nhất)

- **D4. Không còn Delivery Planning** → thứ tự xây unit ở Construction lấy từ DAG trong `unit-of-work-dependency.json` (2.7).
- **D5. Bước CONDITIONAL không nêu điều kiện** (2.2, 2.4, 3.1, 3.2, 3.3) → cờ cấu hình theo project, mặc định bật.
- **D6. Orchestrator-agent ở Construction làm bằng code.** Tài liệu BDD mô tả nó là "Controller / Workflow Engine"; fork/join, LOCK, Cổng G, phân loại lỗi, đếm retry đều tất định.
- **D8. Một PR cho mỗi job**, mỗi unit một commit trên branch `aidlc/<jobId>`. Thêm event `job.blocked` khi FIX vượt 3 lượt cho cùng một lỗi (Human Ask).
- **D11. Chặn truy vấn chéo schema** bằng Spring Modulith `verify()` + ArchUnit + test quét `@Table(schema)` và SQL native. Không tách DB user theo module vì backend dùng một DataSource; tách khi tách service.
- **D12. Giữ 2 điểm con người duyệt** theo đề xuất kiến trúc. Tài liệu Phase 0–2 có cổng duyệt cuối mỗi stage Ideation và trước khi sinh unit ở 2.7; các cổng này do reviewer agent (product-lead, arch-reviewer) đảm nhận, không dừng workflow chờ người.
- **D13. Ánh xạ tên file input ở tài liệu BDD** sang output của pha trước: `user-stories.md` → `stories.md`, `ui-wireframes.md` → `wireframes.md`/`mockups.md`, `execution-plan.md` → `unit-of-work-dependency.md`. Khai báo alias trong `stage-graph.json`.

## Contracts (M1)

- **C1. Tên workflow type cố định `AidlcJob`**, task queue `aidlc-jobs`; không phụ thuộc tên class implementation, đổi tên class không làm hỏng job đang chạy.
- **C2. `eventId` tất định** (`jobId:routingKey:sequence`), để activity publish retry không sinh event mới; consumer dedupe theo id này (AMQP `message-id`).
- **C3. Signal duyệt mang `documentRevision`**: workflow bỏ qua lệnh duyệt nhắm vào bản tài liệu cũ (người duyệt bấm duyệt trong lúc agent đang sửa theo góp ý khác).
- **C4. `ReviewResult` có `deliveryId`** (id delivery của GitHub webhook) để workflow bỏ qua signal trùng khi GitHub giao lại webhook.
- **C5. Góp ý tài liệu nhắm bước cụ thể** (`targetSteps`); rỗng = chạy lại mọi bước agent. Bước phía sau được tính tự động theo quan hệ file input/output trong stage graph (`StageGraphs.downstreamOf`).
- **C6. "Lỗi nghiêm trọng" ở Cổng G = severity HIGH hoặc CRITICAL.** Tài liệu chỉ nói "0 lỗi security/phân quyền mức nghiêm trọng".
- **C7. Ngưỡng mặc định khi 3.2 không ghi rõ:** coverage dòng 80%, nhánh 70%; bộ test bắt buộc `bdd, unit-be, unit-fe, integration, regression, authz`; công cụ bảo mật `sast, sca, bdd-security`.
- **C8. Thời gian chờ duyệt mặc định:** nhắc lại mỗi 24 giờ, hết hạn sau 14 ngày → FAILED + `job.failed`. Cấu hình theo job.
- **C9. Bước CODE do orchestrator** (LOCK, GATE, FIX) cũng nằm trong stage graph với `kind: CODE`, nên thứ tự Construction đều khai báo bằng dữ liệu (`after`).
- **C10. Thêm kiểu tương tác `PIPELINE` (2.1) và `SUPPORT` (Construction: agent hỗ trợ tự viết phần đầu ra của vai mình)** bên cạnh 4 kiểu trong tài liệu.

## Hạ tầng (M0)

- **I1. Temporal có PostgreSQL riêng** (`temporal-postgres`), tách khỏi backend database, đúng với "Temporal có database riêng" trong tài liệu. Dùng image `temporalio/auto-setup` cho local.
- **I2. Một Dockerfile multi-stage** (`infra/docker/Dockerfile`, build arg `MODULE`) cho gateway/backend/worker; build bằng gradle trong container nên `docker compose up --build` không cần JDK trên máy.
- **I3. Java toolchain 21** qua foojay resolver: Gradle tự tải JDK 21 nếu máy chỉ có JDK cũ hơn (Gradle chạy được trên JDK 17).
- **I4. Vault chạy dev mode** (in-memory, root token cố định) chỉ cho local.
- **I5. Object storage local dùng SeaweedFS thay MinIO.** Image `minio/minio` không còn tải được (Docker Hub: repository không tồn tại; quay.io: 401; bitnami: không còn). SeaweedFS có S3 API tương thích; code dùng AWS SDK v2 S3 (endpoint + path-style), nên production trỏ sang MinIO/S3 chỉ cần đổi `S3_ENDPOINT` và khóa. Bucket (`aidlc-workspaces`, `aidlc-artifacts`) do app tạo khi khởi động, không cần container init.
- **I6. Cache Gradle trong Docker build dùng `sharing=locked`**, vì compose build 3 app song song và tranh nhau cache làm build lỗi.

## Backend (M2)

- **D-M2.1. Event có thêm `requestedBy`** (id người start job), để Notification gửi `job.failed` / `job.blocked` cho đúng người mà không phải hỏi module Project.
- **D-M2.2. Role (`ADMIN`, `MEMBER`, `REVIEWER`) nằm ở module `platform`** (module OPEN), vì mọi module cùng kiểm tra quyền. Quyền:
  - start job, tạo/sửa project: MEMBER, ADMIN;
  - duyệt tài liệu, góp ý, review PR, resolve-blocked: REVIEWER, ADMIN;
  - hủy job: người start hoặc ADMIN;
  - quản lý thành viên, quota, kết nối, xóa project: ADMIN.

  Truy cập org khác trả 404 (không lộ là org có tồn tại). Org luôn giữ ít nhất 1 ADMIN.
- **D-M2.3. JWT RS256 do module User/Org phát** (claim `iss=aidlc`, `sub`, `org`, `role`, `email`; hạn mặc định 8 giờ). Backend tự verify bằng public key; public key công khai ở `/api/auth/jwks.json` cho gateway (M8). Không cấu hình PEM thì sinh cặp khóa tạm lúc khởi động: token mất hiệu lực khi restart, chỉ dùng cho dev.
- **D-M2.4. Token OAuth chỉ nằm trong SecretStore**, ở path `orgs/<orgId>/connections/<provider>` (`ConnectionSecrets`, libs/contracts). DB chỉ giữ `secret_ref`. Secret lưu kèm `mode` (`real`/`fake`) để worker chọn client tương ứng (M3).
  - Compose dùng Vault (KV v2, prefix `aidlc/`).
  - Chạy ngoài compose mặc định dùng file mã hóa AES-GCM. Thiếu `aidlc.secrets.local.key` thì tự sinh `.secrets/.master-key` (chỉ dev; thư mục đã nằm trong `.gitignore`).
  - Test dùng in-memory.
- **D-M2.5. Một kết nối Atlassian (OAuth 2.0 3LO) dùng cho cả Confluence và Jira**, vì Atlassian cấp một token cho mọi sản phẩm của site. Có nhiều site thì lấy site đầu tiên và lưu `cloud_id`. Scope tối thiểu: đọc/ghi trang Confluence, đọc/ghi issue Jira, `offline_access`.
- **D-M2.6. GitHub dùng GitHub App (user access token).** Quyền do cấu hình app quyết định (contents, pull requests: read/write; metadata: read) và chỉ áp dụng trên repo đã cài app. Hệ thống không có code gọi API merge: PR chỉ do con người merge.
- **D-M2.7. Chế độ OAuth fake** (`aidlc.connections.mode=fake`, mặc định ở local). Trang đồng ý giả `/api/connections/oauth/fake/authorize` chuyển thẳng về callback, nên luồng authorize → callback → lưu secret chạy thật mà không cần tài khoản Atlassian/GitHub.
  - Trang giả chỉ chấp nhận `redirect_uri` đúng callback đã cấu hình.
  - `state` dùng một lần, hết hạn sau 10 phút, và bị xóa kể cả khi callback lỗi.
- **D-M2.8. Mỗi module một schema, một bộ migration Flyway và một bảng lịch sử Flyway riêng** (`ModuleSchemaMigrator`). Flyway auto-config của Spring Boot bị tắt; JPA chạy sau migration với `ddl-auto=validate`.
  - Ranh giới được kiểm bằng test: `ApplicationModules.verify()`; ArchUnit kiểm `@Table(schema)` đúng module và entity/repository không bị dùng từ module khác; SQL native và file migration không nhắc schema của module khác.
  - Không tách DB role theo module (một DataSource dùng chung). Khi tách service thì tách cả user DB.
- **D-M2.9. Hướng phụ thuộc giữa module** (không vòng):
  - `project` → `userorg.api` (quota), `connection.api` (đã kết nối chưa), `notification.api` (`JobEventReceived` cho SSE);
  - `notification` → `userorg.api` (người nhận).
- **D-M2.10. Phía consumer RabbitMQ làm luôn ở M2** (Notification cần có để chạy được):
  - Topology: exchange `aidlc.events` (topic) → queue `notification.events`.
  - Lỗi xử lý: reject → `aidlc.events.dlx` → `notification.events.retry` (TTL 5 giây) → quay lại queue chính.
  - Quá 5 lần (đếm theo header `x-death`): consumer gửi message vào `notification.events.dlq` rồi ack. Payload không đọc được vào DLQ ngay.
  - Idempotent: ghi `processed_message` (`ON CONFLICT DO NOTHING`) cùng transaction với việc tạo notification; lỗi thì rollback cả hai.
  - Phía publisher ở worker làm ở M6 (D-M6.1).
- **D-M2.11. Người nhận thông báo:**
  - `requirement_gathering.completed`, `development.completed` → REVIEWER + ADMIN;
  - `job.failed` → người start + ADMIN;
  - `job.blocked` → người start + REVIEWER + ADMIN.

  Kênh: in-app (bảng `notification`) + email (stub ghi log).
- **D-M2.12. Quota:** mặc định 3 job đang chạy cùng lúc và 50 job mỗi tháng (UTC) cho mỗi org; vượt quota trả 429. Mỗi project chỉ có một job đang chạy, được chặn bằng partial unique index nên hai request đồng thời cũng không lọt. Phải kết nối cả Atlassian lẫn GitHub mới start được job.
- **D-M2.13. Start job:** ghi job vào DB (flush) rồi mới start workflow trong cùng transaction. Start workflow lỗi thì rollback, không để lại job "ma".
  - `workflowId = jobId`, `WorkflowIdReusePolicy.REJECT_DUPLICATE`; cycle mới là job mới (`cycle + 1`).
  - Kết nối Temporal là lazy, nên backend khởi động được khi Temporal chưa sẵn sàng; query có timeout 5 giây.
- **D-M2.14. Trạng thái job trong DB được đồng bộ từ Temporal theo 2 cách:**
  - khi có người xem job: query `getStatus`;
  - job nền mỗi 10 giây: query; workflow đã đóng thì lấy kết quả.

  Output mới trong `JobStatus.outputs` được ghi vào `document_version` (không trùng `path + version`). Trạng thái đổi thì ghi `job_history` và đẩy SSE.
- **D-M2.15. GitHub webhook:**
  - Xác thực HMAC `X-Hub-Signature-256` (so sánh hằng thời gian); không cấu hình secret thì từ chối mọi webhook.
  - Job lấy từ branch `aidlc/<jobId>`.
  - `X-GitHub-Delivery` là khóa chống trùng (unique `dedupe_key` trong `job_history`), nên GitHub giao lại không gửi signal hai lần. Event không liên quan trả 202 `ignored`.
- **D-M2.16. SSE** `GET /api/orgs/{org}/jobs/{job}/events`: event `job` (JobView) khi trạng thái đổi, event `event` khi có event nghiệp vụ từ RabbitMQ. Danh sách kết nối giữ trong bộ nhớ (một instance); chạy nhiều instance sẽ chuyển sang Redis pub/sub ở M9.

## Integrations (M3)

- **D-M3.1. Chọn bản thật/fake bằng `aidlc.integrations.mode=fake|real`** (mặc định `fake`), áp dụng cho cả Confluence, Jira, GitHub. Chỉ worker dùng `libs/integrations`; backend không gọi API bên ngoài (trừ OAuth ở M2).
  - `fake`: client trong bộ nhớ, mỗi org một bộ, mất khi worker restart (upsert idempotent nên chạy lại vẫn đúng). Không đọc token.
  - `real`: mỗi lần lấy client đọc token còn hạn từ SecretStore. Kết nối tạo bằng OAuth fake (`mode=fake` trong secret) bị từ chối với `NOT_CONNECTED`.
- **D-M3.2. Phân loại lỗi** `IntegrationException.Kind`: chỉ `RATE_LIMITED` (429, hoặc 403 kèm `x-ratelimit-remaining: 0`/`Retry-After`) và `UNAVAILABLE` (mạng, timeout, 5xx) là retry được. Activity ở M4 dùng cờ này để đánh dấu lỗi non-retryable cho Temporal. Thông báo lỗi không chứa token.
- **D-M3.3. Confluence (REST v1 qua `api.atlassian.com/ex/confluence/{cloudId}`):**
  - Khóa idempotent là (space, title), vì Confluence không cho trùng title trong một space. Caller (M4) đặt title ổn định cho mỗi tài liệu.
  - sha256 của Markdown nguồn lưu trong content property `aidlc`: nội dung không đổi thì không tạo version mới.
  - Markdown → storage format bằng commonmark (có bảng GFM); HTML thô bị escape để luôn ra XHTML hợp lệ.
  - Tạo bị lỗi do title đã tồn tại (retry sau khi mất response) → tìm lại và cập nhật.
- **D-M3.4. Jira (REST v3):**
  - Khóa idempotent (`<jobId>:epic`, `<jobId>:<unitId>`) lưu thành label `aidlc-<32 hex sha256>`, tìm bằng `POST /search/jql`. Chỉ số tìm kiếm của Jira cập nhật gần như tức thì; nếu lần tạo trước mất response và search chưa thấy thì có thể tạo trùng (rủi ro chấp nhận).
  - Task gắn epic qua trường `parent`; description đổi sang ADF.
  - `transition(key, status)` chọn transition có tên đích trùng (không phân biệt hoa thường); đã ở trạng thái đó thì bỏ qua. Fake có 4 trạng thái: To Do, In Progress, In Review, Done.
- **D-M3.5. GitHub:**
  - REST cho repo, branch head, PR (một PR mở cho mỗi branch: chưa có thì tạo, có thì cập nhật; label chỉ thêm, không gỡ), tag nhẹ (cùng sha → bỏ qua, khác sha → `CONFLICT`). Không có API merge.
  - Code đẩy lên bằng **JGit** (`GitWorkspace`): mỗi lần clone mới vào thư mục trống, branch chưa có thì tạo từ base, repo rỗng thì tạo branch mồ côi; commit bỏ qua nếu không có thay đổi; push không force, remote có commit mới hơn → `CONFLICT`. Xác thực HTTPS bằng `x-access-token:<token>`.
- **D-M3.6. Fake GitHub dùng git bare repo thật trên đĩa** (`aidlc.integrations.fake.directory/<orgId>/<owner>/<name>.git`, tạo khi dùng lần đầu với một commit README trên base branch), nên luồng clone/commit/push giống hệt bản thật. Trong compose thư mục này là volume `fake-github`.
  - `simulateMerge` (fast-forward base), `simulateChangesRequested` (có thể gắn label `aidlc:design-change`), `simulateClose` giả lập con người và giao webhook đúng định dạng GitHub, ký HMAC, tới `aidlc.integrations.fake.webhook-url` (compose: backend `/api/webhooks/github`).
  - Endpoint để script e2e gọi các hàm giả lập này sẽ thêm ở M9.
  - Ký/verify webhook chuyển vào `libs/contracts` (`GitHubWebhookSignature`) để backend và fake dùng chung; có test hợp đồng ở backend: webhook do fake sinh ra → đúng signal `reviewResult`.
- **D-M3.7. Refresh token ở worker:** token còn dưới 2 phút thì refresh (Atlassian xoay vòng refresh token; GitHub App user token hết hạn sau 8 giờ) và ghi lại SecretStore. Cần client id/secret của OAuth app trong cấu hình worker; thiếu thì báo `UNAUTHORIZED` (kết nối lại). Khóa chống refresh đồng thời chỉ trong một process: chạy nhiều worker có thể làm một bên refresh thất bại (khi đó activity lỗi, kết nối lại).
- **D-M3.8. Worker đọc cùng kho secret với backend** (compose: Vault), nên token backend lưu khi OAuth xong được worker dùng trực tiếp.

## Workflow Requirement Gathering (M4)

- **D-M4.1. Stage graph đọc qua activity** `loadStageGraph`, nên graph nằm trong history: sửa `stage-graph.json` không làm hỏng job đang chạy (replay vẫn thấy graph cũ). Thư mục `skills/` được đóng gói vào jar worker (`classpath:skills/`); `AIDLC_SKILLS_DIR` trỏ ra thư mục ngoài nếu cần.
  - `skills/stage-graph.json` có đủ phần Requirement Gathering (0.1–2.8). Phần Construction để trống, M5 điền.
  - `SKILL.md` và schema làm ở M7.
- **D-M4.2. Vị trí file đầu ra** nằm dưới `aidlc-docs/`:
  - `audit/`, `record/` cho giai đoạn 0;
  - `ideation/` cho 1.x;
  - `inception/` cho 2.x;
  - `codekb/` cho 9 file của 2.1.
  - Contribution của agent hỗ trợ: `inception/contributions/<bước>/<vai>.md`, để 2.2 và 2.4 không ghi đè lên nhau.
  - 2.7 có thêm `unit-of-work-dependency.json` (bản máy đọc được của `.md`). Workflow lấy danh sách unit từ file này.
- **D-M4.3. Biến điều kiện là một bảng phẳng:**
  - `project.hasUi`, `project.modifyExistingOnly`, `project.hasPublicApi`, `project.type`;
  - `flags.<bước>` (mặc định bật);
  - sau 0.2: `workspace.type`, `workspace.detectedType`, `workspace.hasCode`;
  - sau 2.7: `units.count`.

  Điều kiện được đánh giá ngay trước khi chạy bước. Biến chưa có (gõ sai tên, hoặc dùng `units.count` trước 2.7) làm job FAILED, không âm thầm thành "false". Có test bảo đảm mọi điều kiện trong graph chỉ dùng biến đã biết.
- **D-M4.4. Loại dự án do người dùng khai báo thắng kết quả quét.** Vì vậy `workspace.hasCode` (điều kiện của 2.1) bằng `workspace.type == BROWNFIELD`, tức loại dự án sau khi áp khai báo, chứ không phải kết quả quét thô.
  - 0.2 clone base branch chỉ để đọc, rồi đoán tech stack từ manifest: Gradle/Maven, `package.json` (TS/JS, React/Vue/Angular/Svelte), `go.mod`, Python, Rust, .NET, Ruby, PHP. Không có manifest thì dùng `project.defaultTechStack`.
  - 0.1 đọc các trang Confluence người dùng chỉ định vào `record/input-documents.md`. Trang không tồn tại hoặc không có quyền chỉ được ghi chú, không làm job lỗi.
- **D-M4.5. Lưu file đầu ra trong ObjectStore** (`libs/shared`, `aidlc.storage.backend`):
  - compose dùng `s3` (SeaweedFS); chạy ngoài compose mặc định `filesystem`; test dùng `memory`;
  - key có dạng `jobs/<jobId>/v<n>/<path>`;
  - workflow chỉ giữ tham chiếu (`ArtifactRef`: path, key, sha256, version), không giữ nội dung;
  - nội dung giống bản trước thì giữ nguyên version. Nhờ vậy activity retry và vòng sửa không đổi nội dung không sinh phiên bản mới (cả trong DB backend lẫn trên Confluence).
- **D-M4.6. Confluence: mỗi job một trang gốc** `AIDLC job <jobId>`, và mỗi file một trang con có title `<path> · <jobId>`.
  - Title chứa jobId đầy đủ nên hai job không bao giờ ghi đè trang của nhau.
  - File JSON được đặt trong code block.
  - Mọi file trong workspace đều được đẩy lên, kể cả `aidlc-state.md` và `audit.md`.
- **D-M4.7. Jira:**
  - epic có khóa `<jobId>:epic`;
  - mỗi unit một task, khóa `<jobId>:<unitId>`, gắn vào epic;
  - mô tả có link Confluence;
  - vòng sửa cập nhật đúng các issue đó, không tạo trùng.
- **D-M4.8. Chờ duyệt tài liệu:**
  - Mỗi `approvalReminderInterval` không có tín hiệu thì publish event mới `job.approval_reminder` (`detail = documents`). Backend gửi cho REVIEWER và ADMIN.
  - Quá `approvalTimeout` thì job FAILED và có `job.failed`. Sau mỗi lần sửa theo góp ý, mốc hết hạn tính lại từ đầu.
  - Lệnh duyệt chỉ được nhận khi đang chờ duyệt và đúng `documentRevision` hiện tại; lệnh duyệt bản cũ bị bỏ qua.
  - Góp ý đến trong lúc đang sửa được xếp hàng. Góp ý được xử lý trước lệnh duyệt nếu cả hai cùng chờ.
- **D-M4.9. Góp ý:**
  - `targetSteps` rỗng nghĩa là mọi bước agent đã chạy.
  - Bước phía sau được tính theo quan hệ file input/output.
  - Chỉ chạy lại bước AGENT; giai đoạn 0 không chạy lại. Mọi bước chạy lại đều nhận nội dung góp ý.
  - Điều kiện được đánh giá lại; ví dụ 2.7 đổi số unit thì 2.8 có thể đổi giữa chạy và bỏ qua.
  - Sau đó tăng `documentRevision`, đẩy lại Confluence và Jira, rồi publish `requirement_gathering.completed` với `eventId` thứ tự mới (`...:2`).
- **D-M4.10. Hủy:**
  - Signal `cancel` hủy CancellationScope chính. Bước đang chạy bị bỏ, workflow không chờ: activity hiện chưa gửi heartbeat nên nó vẫn chạy nốt ở worker, nhưng kết quả bị bỏ. Runner thật nên gửi heartbeat để dừng sớm.
  - Dọn dẹp (ghi audit và `aidlc-state.md`) chạy trong detached scope.
  - Lệnh hủy từ Temporal UI được xử lý giống signal `cancel`.
  - Trang Confluence và issue Jira đã tạo được giữ lại, không xóa.
- **D-M4.11. Lỗi:**
  - Activity lỗi (sau khi hết lượt retry, hoặc lỗi non-retryable) thì job FAILED và có `job.failed` (`detail` là lý do).
  - Retry theo nhóm activity:

    | Nhóm | Số lần | Timeout |
    | --- | --- | --- |
    | orchestrator | 5 | 5 phút |
    | agent | 3 | 30 phút |
    | Confluence/Jira | 10 | 10 phút, heartbeat mỗi trang |
    | event | 20 | 30 giây |

  - Lỗi không retry:
    - cấu hình thiếu (space, project Jira): `CONFIG`;
    - graph sai: `INVALID_GRAPH`;
    - integration sai quyền hoặc chưa kết nối (D-M3.2);
    - `AgentException(retryable=false)`.
- **D-M4.12. Kiểm tra output của agent:** agent phải ghi đúng và đủ danh sách output khai báo, ghi thêm file khác là lỗi. File unit của 2.7 phải parse được: có ít nhất một unit, id duy nhất, phụ thuộc tồn tại và không có vòng. Output sai được retry như lỗi tạm thời (agent thật có thể lần sau làm đúng).
- **D-M4.13. `AgentRunner` tối thiểu có ngay ở M4** (`libs/agent-contracts`): `AgentRunner`, `AgentRequest`, `AgentWorkspace`, `AgentResult`, `AgentException`, và `StubAgentRunner` sinh nội dung tất định (mặc định 2 unit, unit-2 phụ thuộc unit-1, đổi bằng `AIDLC_STUB_UNIT_COUNT`). M7 bổ sung SandboxClient, LlmGatewayClient, McpToolRegistry, output đúng schema và `failurePlan`.
- **D-M4.14. Phần còn để mốc sau:**
  - Event vẫn chỉ ghi log (`LoggingEventActivities`); RabbitMQ publisher làm ở M6 (đã làm, D-M6.1).
  - Sau khi duyệt, job ở `CONSTRUCTION` tới khi bị hủy, vì Construction làm ở M5. `reviewResult` và `resolveBlocked` lúc này bị bỏ qua.
  - 2.8 bị bỏ qua thì chưa có `phase-check-inception.md`. Tài liệu yêu cầu kiểm tra chạy sau 2.7; việc này để M5 làm cùng LOCK.
- **D-M4.15. Sửa lỗi M3:** `GitWorkspace.checkout` báo "Ref main already exists" khi checkout chính nhánh mặc định (clone đã tạo branch local). Đã thêm test.

## Workflow Construction (M5)

- **D-M5.1. Mỗi unit một workflow con** `AidlcUnitPipeline`, id `<jobId>-<unitId>-r<lượt>` (mỗi lần chạy lại unit là một lượt mới):
  - `ParentClosePolicy.TERMINATE`: job kết thúc thì workflow con dừng theo;
  - hủy kiểu `TRY_CANCEL`: job hủy ngay, không chờ workflow con dọn xong;
  - workflow con báo tiến độ bằng signal nội bộ `unitProgress` (thêm vào `AidlcJobWorkflow`, backend không dùng), nên `getStatus` thấy unit đang ở bước nào.
- **D-M5.2. Lập lịch unit theo DAG của 2.7.** Unit chạy khi mọi unit nó phụ thuộc đã commit, tối đa `maxParallelUnits` cùng lúc. Khi chạy lại một phần (FIX, review), unit không nằm trong kế hoạch coi như đã xong.
- **D-M5.3. Bước per-unit chạy theo `after` trong `construction.perUnit`** (fork/join bằng `Async`): 3.1 ‖ (3.2 → 3.3) → LOCK → 3.5a ‖ 3.5b → COMMIT. Chạy lại từ một bước = bước đó cùng các bước nằm sau nó theo `after`; bước khác giữ kết quả cũ.
- **D-M5.4. 3.1 luôn chạy**, không có cờ, vì LOCK cần `.feature` và `baseline-check.json` (tài liệu BDD: "ngay cả khi tái sử dụng thiết kế cũ, vẫn bắt buộc có kịch bản .feature"). 3.2 và 3.3 tắt được bằng cờ `flags.3.2`, `flags.3.3`; tắt 3.2 thì 3.3 cũng không chạy.
- **D-M5.5. Output dạng mẫu.** Stage graph cho phép mẫu (`backend/**`):
  - output mẫu là tùy chọn, output thường là bắt buộc; ghi file không khớp khai báo là lỗi;
  - `ScopeGuard`: 3.5b không được ghi `backend/`, `frontend/`;
  - 3.5a và 3.5b nhận bản sao workspace lúc bắt đầu, nên không thấy file của nhau (workspace riêng).
- **D-M5.6. LOCK** (`VersionLocker`, hàm thuần). Kiểm tra:
  - 3.1 có `.feature` (ít nhất một Scenario), `domain-rules.md`, `api-contract.yaml` (YAML có `paths`), `baseline-check.json` với `runnerReady = true`;
  - mỗi `AC-<n>` có scenario gắn tag `@AC-<n>`;
  - mỗi endpoint mà AC, scenario hay mock tham chiếu có trong contract;
  - `qa-thresholds.json` và `tech-stack.json` của 3.2 hợp lệ (cần `fe.framework` khi có UI).

  Kết quả:
  - đối chiếu không đạt → chạy lại bước gây lỗi (3.1 hoặc 3.2 → 3.3), lỗi đối chiếu làm góp ý; quá `maxFixAttemptsPerDefect` lần thì job FAILED (`LOCK_REJECTED`), không BLOCKED;
  - nội dung file khóa giống bản trước → giữ phiên bản;
  - khóa lên v2 → danh sách kết quả 3.5a/3.5b/3.6 cũ ghi vào audit là "stale", và chính các bước đó chạy lại.
- **D-M5.7. 3.2 có thêm hai file máy đọc được** (ngoài các file `.md` theo tài liệu):
  - `qa-thresholds.json` (dạng `QaThresholds`): Cổng G dùng ngưỡng chặt nhất của các unit; không unit nào chạy 3.2 → ngưỡng mặc định; dự án không có UI thì không bắt buộc `unit-fe`.
  - `tech-stack.json` (`be.language`, `fe.framework`, ...): thành tech stack cho các bước sau và cho 3.6.
- **D-M5.8. Commit.**
  - Mỗi unit commit mọi file của nó (code và `aidlc-docs/construction/<unit>/`) lên `aidlc/<jobId>`.
  - Hai unit push cùng lúc bị từ chối → activity clone lại và ghi lại, tối đa 5 lần.
  - Báo cáo 3.6, `defect-triage.json` và `human-signoff.md` **không commit**: chúng nằm ở object store và Confluence. Nhờ vậy đầu PR = commit Cổng G đã kiểm tra = commit được gắn tag.
- **D-M5.9. Báo cáo dùng tên trường camelCase** (`commitSha`) theo record trong `libs/contracts`, không dùng `commit_sha` như tài liệu. Schema ở M7 theo đúng tên này.
- **D-M5.10. Cổng G** (`QualityGate`, hàm thuần). Đạt khi:
  - ba báo cáo cùng sha bằng đầu branch;
  - đã chạy đủ bộ test và công cụ bảo mật bắt buộc;
  - coverage dòng và nhánh đạt ngưỡng;
  - mọi scenario đạt và báo cáo QA không có lỗi;
  - không có finding bảo mật mức HIGH hoặc CRITICAL.

  Mỗi lý do không đạt sinh ít nhất một lỗi có category (khóa `gate:*`) để FIX định tuyến. Báo cáo thiếu hoặc hỏng là lỗi RUNNER.
- **D-M5.11. FIX và BLOCKED** (`DefectTriager`, hàm thuần).
  - Tuyến theo category (`DefectCategory.routes()`). Lỗi không gắn unit, hoặc gắn unit không tồn tại, áp cho mọi unit.
  - Số lượt đếm theo khóa lỗi. Lượt thứ `maxFixAttemptsPerDefect + 1` của cùng một lỗi → BLOCKED: publish `job.blocked`, nhắc theo chu kỳ (event nhắc với `detail = blocked`), quá `approvalTimeout` thì FAILED (`BLOCKED_TIMEOUT`).
  - Xử lý BLOCKED:
    - `RETRY`: xóa bộ đếm của các lỗi bị BLOCKED rồi chạy lại theo tuyến đã phân loại;
    - `REROUTE`: tuyến do người chọn, áp cho các unit có lỗi;
    - `ABORT`: job FAILED và publish `job.failed`.
  - `guidance` được chuyển cho agent làm góp ý.
- **D-M5.12. Review PR.**
  - Workflow chỉ nhận `reviewResult` khi đang `AWAITING_PR_REVIEW`; cùng `deliveryId` chỉ xử lý một lần. Review đến dồn sau review đầu tiên bị bỏ (chúng áp cho bản PR cũ).
  - Yêu cầu sửa:
    - `CODE` → 3.5a; `DESIGN` → 3.1 với LOCK mới;
    - áp cho các unit trong `unitIds` (rỗng = mọi unit);
    - rồi 3.6 → Cổng G → cập nhật cùng PR.
  - Duyệt:
    - ghi `human-signoff.md`;
    - gắn tag `aidlc-approved-<jobId>` trên commit Cổng G đã kiểm tra;
    - chuyển Jira sang Done;
    - kết quả là COMPLETED.

    Duyệt từ web app không merge PR: chỉ con người merge (D-M2.6).
  - `ABANDON` → `NEEDS_NEW_CYCLE`. Không có event "job hoàn tất" vì contracts chưa có loại event này.
- **D-M5.13. Jira:** task của unit chuyển sang In Progress khi unit bắt đầu; mọi task và epic chuyển sang Done khi PR được duyệt. Chuyển trạng thái là best-effort: Jira không có trạng thái đó thì chỉ ghi log, không làm hỏng job.
- **D-M5.14. Bước code 2.8c `phase-check-inception`** chạy đúng khi 2.8 bị bỏ, vì điều kiện của nó là phủ định điều kiện của 2.8. Nó ghi `phase-check-inception.md`: bước nào đã chạy, output có đủ không. Khi góp ý tài liệu, bước code phía sau (2.8c) cũng chạy lại.
- **D-M5.15. Confluence ở Construction:** sau Cổng G đạt và sau signoff, đẩy lại mọi file dưới `aidlc-docs/` (code không đẩy). File không phải markdown hiển thị trong khối code (`json`, `yaml`, `gherkin`).
- **D-M5.16. `StubAgentRunner` sinh output Construction từ M5**, sớm hơn kế hoạch M7:
  - output đủ để qua LOCK và Cổng G;
  - đuôi file code theo tech stack;
  - không có UI thì không sinh file frontend;
  - `failurePlan` (`AIDLC_STUB_FAILURE_PLAN`, JSON) đưa lỗi cố ý vào báo cáo 3.6 theo lượt, để chạy được vòng FIX.

  M7 còn: SKILL.md, schema, SandboxClient, LlmGatewayClient, McpToolRegistry. Gói build (`dist/`, Docker image) của 3.6 không được tạo vì stub không build code thật.
- **D-M5.17. Sửa backend khi chạy thử M5:**
  - GET job và đồng bộ định kỳ cùng ghi `document_version` → lỗi trùng khóa (HTTP 500). Giờ cả hai khóa dòng job (`SELECT … FOR UPDATE`) trước khi ghi.
  - Lịch sử job sắp theo cột `seq` (migration `project/V2`) thay vì `at`, vì đồng hồ VM Docker Desktop/WSL2 có thể nhảy lùi.
- **D-M5.18. History cũ không replay được.** Workflow M4 còn mở trên Temporal (nếu có) không replay được với code mới, vì đã thêm bước 2.8c và có lệnh mới sau khi duyệt. Đây là môi trường dev: hủy job cũ hoặc xóa volume Temporal. Khi có job thật thì đổi workflow phải dùng `Workflow.getVersion`.
- **D-M5.19. Test workflow không dùng `getResult()` không giới hạn.** Trên server test time-skipping, long-poll đôi khi bỏ lỡ event hoàn tất và chờ mãi, dù workflow đã xong. Lỗi này làm build treo 23 phút. Giờ test gọi `WorkflowTestHarness.result(wf)`: chờ từng khoảng 10 giây, mỗi lần đọc lại history, tối đa 120 giây.

## RabbitMQ phía worker (M6)

- **D-M6.1. `RabbitEventActivities`** publish lên `aidlc.events`, routing key là loại event:
  - `message-id = eventId` (tất định, D-M1): activity retry hoặc broker giao lại đều mang cùng id, consumer bỏ bản trùng (D-M2.10);
  - message persistent, content-type JSON (UTF-8), `type` = routing key, `app-id = aidlc-worker`, `timestamp` = thời điểm xảy ra, header `x-aidlc-schema-version`.
- **D-M6.2. Chỉ coi là đã publish khi broker ack.** Cấu hình: publisher confirms `correlated`, `publisher-returns`, template `mandatory`. Các trường hợp ném lỗi để Temporal retry activity:
  - broker nack;
  - không có confirm trong `aidlc.events.confirm-timeout` (mặc định 10 giây);
  - mất kết nối;
  - message bị trả về vì không queue nào bind routing key đó, tức consumer chưa khai báo topology. Nhờ đó event không mất âm thầm.

  Lỗi serialize thì không retry (`EVENT_SERIALIZATION`).
- **D-M6.3. Topology:** worker chỉ khai báo exchange (cùng tham số với backend). Queue, retry và DLQ vẫn do consumer sở hữu (D-M2.10). Queue `notification.events` durable, nên khi backend dừng, event vẫn nằm chờ và được xử lý khi backend chạy lại.
- **D-M6.4. Không publish được thì job vẫn chạy.** Activity `publishEvent` retry tối đa 1 giờ (`ActivityPolicies.EVENTS`, backoff tới 1 phút). Hết hạn thì workflow ghi audit `EVENT_NOT_PUBLISHED` và đi tiếp, vì thông báo không đáng để làm hỏng job. Trong thời gian retry, workflow đứng ở bước publish; signal vẫn được nhận và xử lý sau.
- **D-M6.5. `aidlc.events.publisher=rabbit|log`** (env `AIDLC_EVENTS_PUBLISHER`), mặc định `rabbit`. `log` dùng khi chạy worker không có broker. Worker khởi động không cần broker (kết nối lazy); khi đó `/actuator/health` báo RabbitMQ DOWN.
- **D-M6.6. Kiểm thử:**
  - `RabbitEventActivitiesIT` (Testcontainers): message đúng id, header và payload, đọc lại được thành `AidlcEvent`; routing key không có queue → lỗi; broker không chạy → lỗi.
  - `EventPublishingWorkflowTest`: lỗi tạm thời → retry cùng `eventId`; lỗi quá 1 giờ → audit, job tiếp tục.
  - Chống trùng phía consumer đã có test từ M2 (`NotificationMessagingIT`).
  - `scripts/smoke-m6.sh` chạy end-to-end trên compose: worker → RabbitMQ → notification; gửi trùng qua management API không tạo thêm; backend dừng thì event chờ trong queue rồi được xử lý khi bật lại.
- **D-M6.7. Test harness của workflow không còn lỗi không ổn định.** Hai test "worker restart" (`RequirementGatheringWorkflowTest`, `ConstructionWorkflowTest`) đã lỗi không ổn định từ M4/M5: chạy lại trên code M5 lỗi 2 trên 3 lần. Nguyên nhân: test server in-process của Temporal luôn giao task và query cho long-poll cũ nhất. Poll của worker đã `shutdownNow` vẫn nhận task và giữ khoảng 60 giây, còn worker đã `suspendPolling` nhận task rồi không xử lý. Cách sửa:
  - worker của harness chạy **không cache** (`workflowCacheSize = 0`): mỗi workflow task replay lại từ history, nên mọi test workflow đều kiểm tra tính tất định;
  - "restart" trong test chỉ đổi agent runner trên cùng worker. Vì không có cache, trạng thái vẫn được dựng lại bằng replay như worker mới. Kill process worker thật để M9 kiểm tra (`scripts/kill-worker-test.sh` trên compose);
  - `close()` tắt worker nhẹ nhàng và chờ activity đang chạy xong. Trên Windows, file pack JGit đang mở làm JUnit không xóa được `@TempDir`.
- **D-M6.8. Activity không heartbeat dùng kiểu hủy `ABANDON`** (ORCHESTRATOR, CONSTRUCTION, AGENT, EVENTS); PUBLISH có heartbeat nên giữ `TRY_CANCEL`.
  - Activity không heartbeat không nhận được yêu cầu hủy: dù `TRY_CANCEL` hay `ABANDON`, activity vẫn chạy tới xong và kết quả bị bỏ. Hành vi khi hủy job không đổi.
  - Với `TRY_CANCEL`, nếu yêu cầu hủy đến đúng lúc activity vừa xong, test server của Temporal từ chối workflow task (`ACTIVITY_UNKNOWN`) và workflow kẹt. Đây là nguyên nhân thật của lần build treo 23 phút ở M5, xảy ra khi hủy job ngay sau `AWAITING_PR_REVIEW`. Server thật thì thử lại workflow task được.
  - M7: khi agent runtime thật heartbeat, AGENT chuyển lại `TRY_CANCEL` để dừng được agent đang chạy.
  - Workflow cũ đã hủy giữa activity không replay được với cài đặt mới (môi trường dev, D-M5.18).

## M7 – Skills + agent-contracts

- **D-M7.1. Hoãn M7** theo yêu cầu: chưa xây phần liên quan tới agent. Hệ thống vẫn chạy end-to-end bằng `StubAgentRunner` (D-M5.16). Khi làm lại, phần còn thiếu gồm:
  - `skills/README.md`, 11 `roles/*/SKILL.md`, 18 `steps/*/SKILL.md` cùng các schema (traceability, version-lock, bdd-qa-report, ...), và test graph ↔ SKILL.md ↔ schema;
  - `SandboxClient`, `LlmGatewayClient`, `McpToolRegistry`, cùng một `AgentRunner` thật thay bean stub;
  - activity AGENT heartbeat rồi chuyển lại `TRY_CANCEL` (D-M6.8).

  M9 sẽ ghi trong README chỗ thay `StubAgentRunner`.

## M8 – Gateway + pre-signed URL

- **D-M8.1. Gateway xác thực JWT ở biên.** Verify RS256 bằng JWKS của backend (`/api/auth/jwks.json`, có cache), kiểm tra `iss = aidlc` và `exp`.
  - Thiếu token, sai chữ ký, hết hạn hoặc sai issuer → gateway trả 401 JSON (`WWW-Authenticate: Bearer`); request không tới backend.
  - Gateway vẫn chuyển nguyên header `Authorization`: backend verify lại và tự kiểm tra quyền theo org (defense in depth). Gateway không biết gì về org hay role.
  - `public-paths` của gateway phải khớp `SecurityConfig.PUBLIC_PATHS` của backend.
  - Stateless: không session, không request cache, không CSRF (API dùng bearer token, không cookie).
- **D-M8.2. Webhook GitHub đi qua gateway không cần JWT.** Route riêng `/api/webhooks/**`. Body được chuyển nguyên từng byte, backend verify HMAC `X-Hub-Signature-256` (D-M2). Route này có rate limit riêng theo IP.
- **D-M8.3. Rate limit bằng `RequestRateLimiter` + Redis** (token bucket). Ba route; mức đặt qua env:

  | Route | Khóa | Mặc định (replenish/s, burst) |
  |---|---|---|
  | `/api/auth/token`, `/api/signup` | IP | 1, 10 |
  | `/api/webhooks/**` | IP | 10, 50 |
  | `/api/**` | `sub` của JWT, không có thì IP | 20, 40 |

  - IP lấy từ kết nối TCP, không tin `X-Forwarded-For`. Đặt sau load balancer thì cấu hình `server.forward-headers-strategy`.
  - Vượt mức → 429 kèm header `X-RateLimit-*`.
  - **Redis lỗi thì cho qua (fail-open)**, theo hành vi mặc định của `RedisRateLimiter`: mất rate limit tạm thời còn hơn sập toàn bộ API. Health check Redis của gateway tắt vì lý do này.
- **D-M8.4. `X-Request-Id`.** WebFilter chạy trước security. Id client gửi được giữ nếu hợp lệ (`[A-Za-z0-9._:-]{1,128}`), không thì gateway sinh UUID. Id được chuyển tới backend và trả trong mọi response, kể cả 401/429.
- **D-M8.5. CORS xử lý ở gateway.** Origin cho phép lấy từ `AIDLC_CORS_ORIGINS` (mặc định `http://localhost:3000`). Preflight `OPTIONS` không cần token và không tới backend; origin lạ → 403. Không dùng credentials. Header được expose: `X-Request-Id`, `Content-Disposition`, `X-Document-Version`, `X-RateLimit-*`.
- **D-M8.6. Pre-signed URL do backend tạo, không phải gateway.** Chỉ backend biết job thuộc org nào. `GET /api/orgs/{org}/jobs/{job}/documents/link?path&version` hoạt động như sau:
  - kiểm tra quyền như mọi API của job;
  - object key lấy từ `document_version` trong DB, không bao giờ từ client, nên không đọc được key ngoài job;
  - không có `version` thì lấy bản mới nhất;
  - trả `{url, direct, expiresAt}`. URL là pre-signed GET của S3, hạn `aidlc.jobs.document-link-ttl` (mặc định 5 phút), kèm `Content-Disposition: attachment` tên `requirements-v2.md`.

  Trình duyệt tải thẳng từ S3, không đi qua gateway hay backend.
- **D-M8.7. Chữ ký pre-signed gắn với host, nên ký theo `S3_PUBLIC_ENDPOINT`.** Backend gọi S3 bằng host nội bộ (`http://s3:8333`) nhưng ký URL theo host trình duyệt truy cập được (compose: `http://localhost:8333`). Rỗng thì dùng `endpoint`. Ký URL không cần gọi mạng.
- **D-M8.8. Kho không hỗ trợ pre-sign** (filesystem, bộ nhớ: dev và test) thì link trả `direct=false`, URL là `GET .../documents/content?path&version` của backend (cần token). Endpoint `content` cũng dùng được trực tiếp; nó trả `X-Document-Version` và content-type theo đuôi file. Backend compose chuyển sang `AIDLC_STORAGE_BACKEND=s3` để đọc cùng bucket với worker.
- **D-M8.9. Kiểm thử:**
  - `GatewayIT`: gateway thật, backend giả bằng WireMock phục vụ JWKS từ khóa RSA của test, Redis thật qua Testcontainers. Phủ: token hợp lệ được chuyển tiếp; 4 loại token sai → 401 và backend không nhận request; public path, webhook (body nguyên vẹn); 429 theo user và theo IP; mỗi user một bucket; CORS; request id.
  - `ObjectStoreTest`: pre-signed URL trên SeaweedFS thật, tải được không cần credential, sửa key → 403.
  - `DocumentDownloadIT`: link fallback, chọn version, org khác → 404.
  - `scripts/smoke-m8.sh`: chạy cả luồng trên compose.
- **D-M8.10. Khóa JWT tạm (dev) dùng `kid` mới mỗi lần backend khởi động** (`aidlc-1-<8 hex>`). Gateway cache JWKS theo `kid`:
  - trước đây `kid` không đổi nên sau khi backend restart, token mới ký bằng khóa mới vẫn bị gateway từ chối, vì gateway giữ public key cũ (smoke-m6 phát hiện);
  - nay gặp `kid` lạ thì gateway tải lại JWKS (test `rotatedKeyWithNewKidIsPickedUpFromJwks`).

  Production đặt khóa qua `AIDLC_JWT_PRIVATE_KEY`/`AIDLC_JWT_PUBLIC_KEY`. Khi xoay khóa phải đổi `AIDLC_JWT_KEY_ID`.

## M9 – Realtime + e2e + README

- **D-M9.1. SSE `/jobs/{id}/events` gộp ba nguồn:**
  - `JobChanged` sau commit (duyệt, webhook, đồng bộ);
  - event nghiệp vụ từ RabbitMQ;
  - poll Temporal mỗi `aidlc.jobs.sse-poll-interval` (2 giây), chỉ cho job đang có người xem. Lý do: tiến độ từng unit và Cổng G chỉ có trong query, không phải lúc nào cũng làm đổi DB.

  Cách gửi:
  - event `job` mang `JobView` đầy đủ kèm `live`. View giống lần trước thì không gửi lại.
  - Mỗi job chỉ một luồng gửi tại một thời điểm, nên view cũ không đến sau view mới.
  - Có `id` tăng dần và `retry: 3000`. Kết nối lại chỉ cần ảnh chụp đầu tiên, không dùng `Last-Event-ID`. Event nghiệp vụ bị lỡ vẫn có trong notification.
  - Comment `:keepalive` mỗi 15 giây, để proxy không cắt kết nối và để phát hiện client đã đi.
  - Job kết thúc thì gửi `end` rồi đóng stream. Kết nối vào job đã kết thúc thì nhận ảnh chụp + `end` ngay.
  - Xác thực bằng header `Authorization`. Không nhận token qua query string, để token không vào access log. Web app dùng `fetch` để đọc stream.
- **D-M9.2. Fan-out SSE giữa nhiều instance backend:** `aidlc.jobs.sse-fanout=local|redis` (compose: `redis`).
  - Tín hiệu (`jobId`, event nếu có) đi qua Redis pub/sub kênh `aidlc:sse:jobs`. Mọi instance, kể cả instance gửi, nhận tín hiệu rồi tự đọc DB và gửi cho client của mình.
  - Redis lỗi thì client vẫn cập nhật qua poll. Health check Redis của backend tắt, vì Redis không bắt buộc.
- **D-M9.3. Heartbeat tự động cho activity** (`AutoHeartbeatInterceptor`, gắn vào mọi worker, kể cả test harness): heartbeat mỗi 5 giây trong lúc activity chạy. ORCHESTRATOR, CONSTRUCTION và AGENT có `HeartbeatTimeout` 30 giây.
  - Lý do: `kill-worker-test` cho thấy, không có heartbeat thì activity đang chạy dở lúc worker chết phải chờ hết `StartToCloseTimeout` (tới 30 phút với bước agent) mới được giao lại. Nay chờ khoảng 30 giây.
  - Kiểu hủy vẫn là `ABANDON` (D-M6.8).
- **D-M9.4. Dev endpoint GitHub fake trên worker** (`/dev/fake-github/...`, chỉ khi `AIDLC_INTEGRATIONS_MODE=fake`): merge, request changes (có cờ đổi thiết kế), đóng PR, xem webhook đã giao, xem tag.
  - Đặt ở worker vì GitHub fake sống trong process worker.
  - GitHub fake giao webhook có HMAC **qua gateway**, như GitHub thật, nên `e2e.sh` kiểm tra cả đường webhook → signal `reviewResult`.
  - Thêm `AIDLC_STUB_STEP_DELAY` để giả lập agent chạy lâu cho `kill-worker-test.sh`.
- **D-M9.5. Job chỉ kết thúc khi workflow đã đóng.** Query có thể báo `COMPLETED` trước khi workflow chạy xong các activity cuối (publish event). Trước đây backend kết thúc job ngay từ query, nên mất `releaseTag` của `JobResult` (lỗi `e2e.sh` phát hiện).
  - Nay trạng thái từ query chỉ cập nhật `state`. `endedAt` (và event SSE `end`) chỉ có khi đọc được `JobResult`.
  - `GET job` thấy trạng thái cuối thì đọc luôn `JobResult`.
- **D-M9.6. `e2e.sh` và `kill-worker-test.sh` tạo lại container worker** với biến của stub (`AIDLC_STUB_FAILURE_PLAN`, `AIDLC_STUB_STEP_DELAY`), rồi trả worker về cấu hình mặc định khi xong (`KEEP_WORKER=1` để giữ). Lỗi cố ý áp cho mọi job trong lúc script chạy; đây là môi trường dev.
