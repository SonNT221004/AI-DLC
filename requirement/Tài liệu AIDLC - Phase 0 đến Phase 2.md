# Tài liệu AIDLC - Phase 0 đến Phase 2

Cập nhật: 22/12/2026

## 1. Danh mục các agent

Hệ thống dùng quy ước tên `aidlc-<vai trò>-agent`, gồm 9 agent thực thi, 2 reviewer và 1 orchestrator chạy bằng code. Bộ agent được điều chỉnh từ AWS AI-DLC cho bối cảnh không phụ thuộc AWS, không thuộc ngành có quy định chặt và một team.

| Agent | Ánh xạ AWS AI-DLC | Bước phụ trách | Chế độ chạy | Nhiệm vụ |
| --- | --- | --- | --- | --- |
| aidlc-orchestrator | Orchestrator (engine) | 0.1, 0.2, 0.3 (chạy); điều phối xuyên suốt | Code, không dùng LLM | Tạo khung thư mục, quét và phân loại dự án, lập kế hoạch stage, giữ trạng thái và audit, chọn bước kế tiếp. |
| aidlc-product-agent | aidlc-product-agent | 1.1, 1.2, 1.4, 2.3, 2.4 (chủ trì); 1.3, 2.5, 2.7 (hỗ trợ) | Inline | Nắm ý định, chốt phạm vi, tổng hợp bàn giao, viết yêu cầu và user story; kiểm tra thiết kế theo ý định và story; góp ý khả thi, ưu tiên khi chia unit. |
| aidlc-architect-agent | aidlc-architect-agent | 2.2, 2.6, 2.7, 2.8 (chủ trì); 1.1, 2.1 (hỗ trợ) | Inline | Cung cấp bối cảnh kỹ thuật, tổng hợp quy ước team, thiết kế thành phần, chia unit, chốt contract; tổng hợp codekb. |
| aidlc-design-agent | aidlc-design-agent | 1.3, 2.5 (chủ trì); 2.4, 2.6 (hỗ trợ) | Inline | Phác thảo và hoàn thiện mockup, luồng tương tác; góp ý trải nghiệm và cấu trúc thành phần UI. |
| aidlc-developer-agent | aidlc-developer-agent | 2.1 (chủ trì); 2.2, 2.4 (hỗ trợ) | Inline | Quét mã nguồn có sẵn; góp ý code style và góc nhìn kỹ thuật cho story. |
| aidlc-quality-agent | aidlc-quality-agent | 2.2, 2.4 (hỗ trợ) | Inline, ghi contribution riêng | Góp ý cách kiểm thử của team và tiêu chí chấp nhận của story. |
| aidlc-devsecops-agent | aidlc-devsecops-agent + aidlc-compliance-agent | 2.2 (hỗ trợ) | Inline, ghi contribution riêng | Góp ý quy ước bảo mật, tuân thủ và triển khai của team. |
| aidlc-platform-agent | aidlc-aws-platform-agent (bỏ ràng buộc AWS) | 2.6, 2.8 (hỗ trợ) | Inline | Nêu ràng buộc nền tảng, dịch vụ và hạ tầng sẵn có. |
| aidlc-knowledge-agent | Bổ sung mới | 1.1, 2.3 (hỗ trợ) | Inline | Tra cứu tài liệu nội bộ, thuật ngữ và quy định của tổ chức. |
| aidlc-data-agent | Bổ sung mới | 2.6 (hỗ trợ) | Inline | Góp ý mô hình dữ liệu và quyền riêng tư. |
| aidlc-product-lead-agent | aidlc-product-lead-agent (reviewer) | 1.1, 1.3, 1.4, 2.3 (reviewer) | Subagent riêng, model khác | Review độc lập bản nháp sản phẩm và requirements. |
| aidlc-architecture-reviewer-agent | aidlc-architecture-reviewer-agent (reviewer) | 2.7 (reviewer) | Subagent riêng, model khác | Chấm độc lập cách chia unit và phụ thuộc. |

## 2. Ranh giới trách nhiệm

Mỗi agent có một vùng việc rõ ràng và không làm thay phần của agent khác. Reviewer chỉ chấm, không sửa bản nháp.

| Agent | Trách nhiệm chính | Ranh giới |
| --- | --- | --- |
| aidlc-orchestrator | Chọn bước kế tiếp, giữ `aidlc-state.md` và audit, kiểm tra truy vết giữa các file. | Không dùng LLM, không viết nội dung nghiệp vụ. |
| aidlc-product-agent | Nguồn chân lý cho ý định, phạm vi, yêu cầu và story. | Không quyết định kiến trúc hay cách chia unit. |
| aidlc-architect-agent | Nguồn chân lý cho bối cảnh kỹ thuật, thiết kế thành phần, unit và contract. | Không viết code sản phẩm, không tự đổi phạm vi đã chốt. |
| aidlc-design-agent | Mockup, luồng tương tác, cấu trúc thành phần UI. | Không đổi yêu cầu nghiệp vụ; mọi thay đổi phải đối chiếu story. |
| aidlc-developer-agent | Đọc hiểu mã nguồn có sẵn, đánh giá tính khả thi khi viết code. | Ở phase 0 đến 2 chỉ phân tích và góp ý, chưa viết code. |
| aidlc-quality-agent | Cách kiểm thử của team, tiêu chí chấp nhận đo được. | Chỉ ghi file contribution của mình, không sửa bản nháp của lead. |
| aidlc-devsecops-agent | Bảo mật ứng dụng, tuân thủ, quy ước triển khai. | Không kiểm toán pháp lý chuyên sâu; dự án ngành có quy định chặt nên tách lại compliance-agent. |
| aidlc-platform-agent | Ràng buộc nền tảng, dịch vụ và hạ tầng sẵn có. | Không gắn với một nhà cung cấp cloud cụ thể. |
| aidlc-knowledge-agent | Tra cứu tài liệu nội bộ, thuật ngữ, quy định của tổ chức. | Chỉ cung cấp thông tin có nguồn, không tự kết luận nghiệp vụ. |
| aidlc-data-agent | Mô hình dữ liệu, migration, quyền riêng tư. | Không quyết định kiến trúc tổng thể. |
| aidlc-product-lead-agent | Review độc lập bản nháp sản phẩm và requirements. | Chạy bằng model khác lead; chỉ chấm và nêu lỗi, không sửa. |
| aidlc-architecture-reviewer-agent | Review độc lập cách chia unit và đồ thị phụ thuộc. | Chạy bằng model khác lead; chỉ chấm và nêu lỗi, không sửa. |

## 3. Phase 0: Initialization

Phase 0 chạy hoàn toàn bằng code trong một lệnh, không dùng LLM và không có cổng duyệt. Kết quả cuối là `aidlc-state.md`, file mà mọi phase sau dựa vào để biết cần chạy stage nào.

![Luồng agent phase 0 Initialization](images/phase0_initialization.png)

| Bước | Chế độ & Agent tham gia | Đầu vào | Đầu ra | Điều kiện thoát / Ràng buộc |
| --- | --- | --- | --- | --- |
| 0.1 Workspace Scaffold | ALWAYS · Tự động · aidlc-orchestrator | Lệnh `/aidlc` của người dùng | Khung thư mục của intent, `verification/`, `knowledge/`, `codekb/`, `audit/` | Chạy lại nhiều lần vẫn cho cùng kết quả; không có cổng duyệt. |
| 0.2 Workspace Detection | ALWAYS · Tự động · aidlc-orchestrator | Khung thư mục (0.1); quét chỉ đọc file dự án: manifest, cấu hình framework, `.gitmodules` | Phân loại greenfield / brownfield, tech stack, sự kiện `WORKSPACE_SCANNED` | Loại dự án do người dùng khai báo thắng kết quả quét. |
| 0.3 State Initialization | ALWAYS · Tự động · aidlc-orchestrator | Phân loại (0.2), scope, `stage-graph.json`, `scope-grid.json` | `aidlc-state.md`, sự kiện `WORKSPACE_INITIALISED` | Dự án greenfield tự động bỏ qua 2.1 Reverse Engineering; kích hoạt stage đầu của phase 1. |

## 4. Phase 1: Ideation

Phase 1 quyết định có nên làm và làm đến đâu, kết thúc bằng `initiative-brief.md` và `decision-log.md`. So với AWS, phase này bỏ Market Research, Feasibility và Team Formation, còn 4 stage đánh số từ 1.1 đến 1.4. Mỗi stage kết thúc bằng một cổng duyệt của con người.

![Luồng agent phase 1 Ideation](images/phase1_ideation.png)

| Bước | Chế độ & Agent tham gia | Đầu vào | Đầu ra | Điều kiện thoát / Ràng buộc |
| --- | --- | --- | --- | --- |
| 1.1 Intent Capture | ALWAYS · Inline · aidlc-product-agent (Lead) · aidlc-architect-agent, aidlc-knowledge-agent (Hỗ trợ) · aidlc-product-lead-agent (Reviewer) | Mô tả dự án, tài liệu người dùng chỉ định, file cũ trong `record/`, quy tắc trong `memory/` | `intent-statement.md`, `stakeholder-map.md` | Giả định được người dùng xác nhận; reviewer chấm một lượt trước cổng duyệt. |
| 1.2 Scope Definition | ALWAYS · Inline · aidlc-product-agent (Lead) | `intent-statement.md` (1.1) | `scope-document.md`, `intent-backlog.md` | `scope-document.md` là ranh giới chính thức của dự án; vì không còn bước Feasibility, các ràng buộc kỹ thuật đã biết được ghi thẳng vào scope. |
| 1.3 Rough Mockups | CONDITIONAL (chỉ khi có UI) · Inline · aidlc-design-agent (Lead) · aidlc-product-agent (Hỗ trợ) · aidlc-product-lead-agent (Reviewer) | `intent-statement.md`, `scope-document.md`, `intent-backlog.md` | `wireframes.md`, `user-flow.md` | Bản phác được đối chiếu với ý định; output được 2.5 dùng lại. |
| 1.4 Approval and Handoff | ALWAYS · Inline · aidlc-product-agent (Lead) · aidlc-product-lead-agent (Reviewer) | Toàn bộ file của 1.1 đến 1.3 | `initiative-brief.md`, `decision-log.md`, `phase-check-ideation.md` | Kiểm tra ranh giới phase: đủ file, truy vết được, nhất quán; con người duyệt để sang Inception. |

## 5. Phase 2: Inception

Phase 2 biến ý định thành yêu cầu, story, unit và contract cho Construction. Phase kết thúc ở 2.8 vì đã bỏ Delivery Planning; Construction xếp thứ tự unit theo `unit-of-work-dependency.md`. Hai điểm dễ lan lỗi nhất (2.3 và 2.7) có reviewer độc lập chạy bằng model khác. Ở 2.2 và 2.4, agent hỗ trợ chạy song song, không thấy bài của nhau và chỉ ghi `contributions/<agent>.md` của riêng mình.

![Luồng agent phase 2 Inception](images/phase2_inception.png)

| Bước | Chế độ & Agent tham gia | Đầu vào | Đầu ra | Điều kiện thoát / Ràng buộc |
| --- | --- | --- | --- | --- |
| 2.1 Reverse Engineering | CONDITIONAL (chỉ dự án có code) · Pipeline · aidlc-developer-agent (Lead) → aidlc-architect-agent (Hỗ trợ, ghi output) | `aidlc-state.md`, mã nguồn hiện có | `developer-scan.md` (developer); 9 file trong `codekb/` (architect) | Architect ghi vào thư mục tạm rồi mới publish; codekb dùng chung cho cả space. |
| 2.2 Practices Discovery | CONDITIONAL · Hub-and-spoke · aidlc-architect-agent (Lead) · aidlc-quality-agent, aidlc-developer-agent, aidlc-devsecops-agent (Hỗ trợ) | `aidlc-state.md`, `memory/` (org, team, project), `branching-strategies.md`, codekb | `team-practices.md`, `discovered-rules.md`, `evidence.md`, 3 file contribution | Engine kiểm tra đủ 3 file contribution; sau khi duyệt, nội dung được đưa vào `memory/team.md` và `memory/project.md`. |
| 2.3 Requirements Analysis | ALWAYS · Inline · aidlc-product-agent (Lead) · aidlc-knowledge-agent (Hỗ trợ) · aidlc-product-lead-agent (Reviewer) | Mô tả dự án, intent và scope từ Ideation, team practices, codekb | `requirements.md` (mã FR/NFR), `traceability.json` | Không đi tiếp khi câu trả lời còn mơ hồ; reviewer chấm trước cổng duyệt. |
| 2.4 User Stories | CONDITIONAL · Mob · aidlc-product-agent (Lead) · aidlc-design-agent, aidlc-developer-agent, aidlc-quality-agent (Hỗ trợ) | `requirements.md`, codekb | `stories.md`, `personas.md`, 3 file contribution | Bất đồng được phản biện thêm một vòng; ý kiến chưa thống nhất được nêu tại cổng duyệt. |
| 2.5 Refined Mockups | CONDITIONAL (chỉ khi có UI) · Inline · aidlc-design-agent (Lead) · aidlc-product-agent (Hỗ trợ) | `wireframes.md` (1.3), `stories.md`, `requirements.md`, quy tắc thiết kế | `mockups.md`, `interaction-spec.md`, `accessibility-checklist.md` | Product đối chiếu thiết kế với story. |
| 2.6 Domain Design | CONDITIONAL (bỏ qua nếu chỉ sửa thành phần cũ) · Inline · aidlc-architect-agent (Lead) · aidlc-platform-agent, aidlc-design-agent, aidlc-data-agent (Hỗ trợ) | `requirements.md`, `stories.md`, `architecture.md`, `component-inventory.md` | `components.md`, `decisions.md` (ADR) | Quyết định kiến trúc được ghi lại kèm lý do. |
| 2.7 Units Generation | ALWAYS · Inline · aidlc-architect-agent (Lead) · aidlc-product-agent (Hỗ trợ) · aidlc-architecture-reviewer-agent (Reviewer) | `components.md`, `decisions.md`, `requirements.md`, `stories.md`, `mockups.md` | `unit-of-work.md`, `unit-of-work-dependency.md`, `unit-of-work-story-map.md` | Người dùng duyệt kế hoạch chia trước khi sinh unit; mọi story phải thuộc ít nhất một unit; đồ thị phụ thuộc quyết định thứ tự xây ở Construction. |
| 2.8 Contract Design | CONDITIONAL (bỏ qua nếu chỉ có một unit, không có API công khai) · Inline · aidlc-architect-agent (Lead) · aidlc-platform-agent (Hỗ trợ) | `unit-of-work.md`, `unit-of-work-dependency.md`, `components.md`, `requirements.md` | `contract-summary.md`, `phase-check-inception.md` | Contract được chốt cố định; kiểm tra ranh giới phase trước khi sang Construction (nếu 2.8 bị bỏ qua thì kiểm tra chạy sau 2.7). |

## 6. Khác biệt so với AWS AI-DLC và nguồn

| Vị trí | Thay đổi | Lý do |
| --- | --- | --- |
| Phase 1 | Bỏ Market Research, Feasibility và Team Formation; đánh số lại 1.1 đến 1.4 | Dự án đã xác định sản phẩm và chỉ có một team. Rủi ro: ràng buộc kỹ thuật có thể lộ muộn ở 2.6. |
| Phase 2 | Bỏ Delivery Planning; phase kết thúc ở 2.8 | Thứ tự xây dựng lấy từ đồ thị phụ thuộc unit ở 2.7. |
| Toàn bộ | Bỏ aidlc-delivery-agent | Không còn stage nào cần đến sau khi bỏ Team Formation và Delivery Planning. |
| Toàn bộ | compliance gộp vào devsecops | Không thuộc ngành có quy định chặt. |
| Toàn bộ | aws-platform đổi thành platform | Không phụ thuộc AWS. |
| 2.2 | architect thay pipeline-deploy làm lead | Tìm quy ước team gần với vai trò kiến trúc hơn. |
| 1.1, 2.3 | Thêm aidlc-knowledge-agent | Giảm số câu hỏi phải hỏi con người về nghiệp vụ nội bộ. |
| 2.6 | Thêm aidlc-data-agent | Bộ agent của AWS không có agent chuyên về dữ liệu. |
| 2.3, 2.7 | Thêm reviewer độc lập chạy bằng model khác | Lỗi ở yêu cầu và cách chia unit lan xuống mọi bước sau. |

Bộ agent điều chỉnh chưa được kiểm chứng trên dự án thật. Nên chạy cùng vài dự án mẫu trên bản gốc và bản điều chỉnh để so số lỗi reviewer bắt được, số câu hỏi và lượng token.

### Nguồn

- [awslabs/aidlc-workflows](https://github.com/awslabs/aidlc-workflows)
- [Initialization](https://awslabs.github.io/aidlc-workflows/reference/04-stages/initialization/)
- [Ideation](https://awslabs.github.io/aidlc-workflows/reference/04-stages/ideation/)
- [Inception](https://awslabs.github.io/aidlc-workflows/reference/04-stages/inception/)
- [Phases and Stages](https://awslabs.github.io/aidlc-workflows/guide/04-phases-and-stages/)
