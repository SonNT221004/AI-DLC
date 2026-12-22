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

## Hạ tầng (M0)

- **I1. Temporal có PostgreSQL riêng** (`temporal-postgres`), tách khỏi backend database, đúng với "Temporal có database riêng" trong tài liệu. Dùng image `temporalio/auto-setup` cho local.
- **I2. Một Dockerfile multi-stage** (`infra/docker/Dockerfile`, build arg `MODULE`) cho gateway/backend/worker; build bằng gradle trong container nên `docker compose up --build` không cần JDK trên máy.
- **I3. Java toolchain 21** qua foojay resolver: Gradle tự tải JDK 21 nếu máy chỉ có JDK cũ hơn (Gradle chạy được trên JDK 17).
- **I4. Vault chạy dev mode** (in-memory, root token cố định) chỉ cho local.
- **I5. Object storage local dùng SeaweedFS thay MinIO.** Image `minio/minio` không còn tải được (Docker Hub: repository không tồn tại; quay.io: 401; bitnami: không còn). SeaweedFS có S3 API tương thích; code dùng AWS SDK v2 S3 (endpoint + path-style), nên production trỏ sang MinIO/S3 chỉ cần đổi `S3_ENDPOINT` và khóa. Bucket (`aidlc-workspaces`, `aidlc-artifacts`) do app tạo khi khởi động, không cần container init.
- **I6. Cache Gradle trong Docker build dùng `sharing=locked`**, vì compose build 3 app song song và tranh nhau cache làm build lỗi.
