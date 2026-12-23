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
  - M6 còn phía publisher ở worker.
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
