# Đề xuất hệ thống AIDLC

Dec 20, 2026 · @Son

## Tóm tắt

Đề xuất xây dựng hệ thống AIDLC: người dùng chỉ nhập ý định, agent soạn tài liệu yêu cầu và thiết kế, chia task và viết code. Con người giữ vai trò duyệt ở hai điểm chốt: duyệt tài liệu và review Pull Request.

Đội vẫn dùng Confluence, Jira và GitHub như hiện tại. Thay đổi nằm ở chỗ ai làm từng bước, không phải tool.

- **Phần 1:** quy trình Scrum hiện tại và tool dùng ở từng bước.

- **Phần 2:** kiến trúc đề xuất và lý do cho từng quyết định.

- **Phần 3:** workflow mới khi hệ thống đi vào sử dụng.

## Phần 1: Quy trình làm việc hiện tại

Đội làm theo Scrum, mỗi sprint kéo dài 1–4 tuần. Tài liệu yêu cầu nằm trên Confluence, backlog và task trên Jira, code trên GitHub. Mọi bước đều do con người thực hiện.

![quy trình Scrum hiện tại · tool ở từng bước](images/quy-trinh-scrum-hien-tai.png)

quy trình Scrum hiện tại · tool ở từng bước

Confluence và Jira dùng ở khâu backlog và planning, GitHub ở khâu phát triển; các buổi họp chưa gắn tool.

| Bước                 | Ai làm                        | Tool                                          | Đầu ra                    |
|----------------------|-------------------------------|-----------------------------------------------|---------------------------|
| Product backlog      | Product owner                 | Confluence (tài liệu yêu cầu), Jira (backlog) | Danh sách yêu cầu ưu tiên |
| Sprint planning      | Cả nhóm, họp                  | Jira                                          | Danh sách việc của sprint |
| Thiết kế, code, test | Nhóm phát triển               | GitHub                                        | Code, Pull Request        |
| Daily scrum          | Nhóm phát triển, họp mỗi ngày | Chưa xác định                                 | Cập nhật tiến độ          |
| Increment            | Nhóm phát triển               | GitHub                                        | Bản phần mềm chạy được    |
| Sprint review        | Cả nhóm, họp                  | Chưa xác định                                 | Demo, phản hồi            |
| Retrospective        | Cả nhóm, họp                  | Chưa xác định                                 | Cải tiến cách làm việc    |

Câu hỏi mở: các buổi họp (daily scrum, sprint review, retrospective) đang dùng tool nào, nếu có.

## Phần 2: Kiến trúc đề xuất

Kiến trúc dùng modular monolith cho phần nghiệp vụ và thêm ba lớp mới cho agent: durable workflow engine, agent runtime và LLM gateway. Confluence, Jira, GitHub đứng ngoài hệ thống như external services.

![Kiến trúc nền tảng AIDLC](images/kien-truc-aidlc.png)

Nét liền là gọi đồng bộ, nét đứt là event bất đồng bộ qua RabbitMQ; chữ nhỏ dưới nhãn là giao thức.

### Các lớp

| Lớp                     | Vai trò                                                  | Thành phần chính                                                                                            |
|-------------------------|----------------------------------------------------------|-------------------------------------------------------------------------------------------------------------|
| User                    | Nhập ý định, duyệt tài liệu, review PR, theo dõi tiến độ | Web app                                                                                                     |
| API Gateway             | Cửa vào duy nhất từ bên ngoài                            | Auth, rate limit, routing                                                                                   |
| Backend                 | Logic nghiệp vụ, một ứng dụng chia module                | Module User / Org, Project, Connection, Notification                                                        |
| Event bus               | Truyền event bất đồng bộ giữa các thành phần             | RabbitMQ                                                                                                    |
| Durable workflow engine | Điều phối 2 phase, giữ trạng thái job                    | Temporal: Requirement Gathering, Development                                                                |
| External services       | Nơi lưu tài liệu, task, code                             | Confluence, Jira, GitHub                                                                                    |
| Agent runtime           | Chạy agent cho từng phase                                | Orchestrator agent, Agent pool, Sandbox pool                                                                |
| LLM gateway             | Một cửa gọi model cho mọi agent                          | Routing, queue và concurrency limit, load balancing, usage metering                                         |
| Model SelfHost          | Model chạy trên hạ tầng nội bộ                           | Inference server, model mở                                                                                  |
| Infrastructure          | Hạ tầng dùng chung                                       | Backend database (mỗi module một schema), Temporal DB, cache, secret vault, object storage, Kubernetes, GPU |

### Các bước nhỏ trong Requirement Gathering

Requirement Gathering chia thành 3 giai đoạn với 18 bước. Mỗi bước có một agent Lead chịu trách nhiệm đầu ra, và đầu ra là file Markdown làm đầu vào cho bước sau.

| Giai đoạn              | Các bước                                                                                                                                                                                                | Ai làm                                         | Đầu ra chính                                                                                          |
|------------------------|---------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------|------------------------------------------------|-------------------------------------------------------------------------------------------------------|
| 0\. Khởi tạo workspace | 0.1 Workspace Scaffold, 0.2 Workspace Detection, 0.3 State Initialization                                                                                                                               | Orchestrator, chạy bằng code, không dùng agent | Khung thư mục, phân loại greenfield/brownfield, tech stack, aidlc-state.md                            |
| 1\. Ideation           | 1.1 Intent Capture, 1.2 Feasibility, 1.3 Scope Definition, 1.4 Team Formation, 1.5 Rough Mockups, 1.6 Approval and Handoff                                                                              | Lead: product, architect, design               | intent-statement.md, feasibility-assessment.md, scope-document.md, wireframes.md, initiative-brief.md |
| 2\. Inception          | 2.1 Reverse Engineering, 2.2 Practices Discovery, 2.3 Requirements Analysis, 2.4 User Stories, 2.5 Refined Mockups, 2.6 Domain Design, 2.7 Units Generation, 2.8 Contract Design, 2.9 Delivery Planning | Lead: developer, architect, product, design    | requirements.md, stories.md, components.md, unit-of-work.md, contract-summary.md, bolt-plan.md        |

Các agent tương tác theo bốn kiểu:

- **Cung cấp bối cảnh (một chiều):** agent khác đưa thông tin cho Lead. Ví dụ ở 1.1, knowledge đưa thuật ngữ và quy định nội bộ; ở 2.6, platform, design và data đưa ràng buộc cho architect.

- **Góp ý bản nháp (hai chiều):** agent đọc bản nháp của Lead và ghi contribution riêng, Lead tổng hợp. Ví dụ ở 1.2, 2.2 và 2.4.

- **Đối chiếu:** Lead gửi đầu ra cho agent khác kiểm tra. Ví dụ ở 1.5, product kiểm tra wireframe theo intent; ở 2.9, architect đối chiếu thứ tự Bolt với DAG.

- **Reviewer chấm:** product-lead hoặc arch-reviewer chấm đầu ra. Ở 2.3 và 2.7, reviewer dùng model khác với Lead để tránh model tự chấm bài của mình.

Một số bước chỉ chạy khi cần: 1.4 khi có nhiều team, 2.1 khi dự án đã có code, 2.2 chỉ dùng codekb khi có code.

Về kiến trúc: các vai product, architect, design, developer, quality, platform, devsecops, data, knowledge và các reviewer chính là các agent trong Agent pool. Thứ tự các bước do workflow điều phối, nên thêm hay bỏ một bước không đổi kiến trúc.

### Quyết định kiến trúc

| Quyết định                                                 | Lý do chính                                                                            | Đánh đổi                                                                 |
|------------------------------------------------------------|----------------------------------------------------------------------------------------|--------------------------------------------------------------------------|
| Modular monolith cho nghiệp vụ, phần agent chạy tách riêng | Một đội vận hành được, ít thành phần, ranh giới module rõ để tách sau                  | Không deploy, scale riêng từng module; phải giữ kỷ luật ranh giới module |
| Agent chỉ làm phần cần suy luận                            | Phần tất định viết bằng code chạy ổn định, dễ test                                     | Phải phân định rõ việc nào giao agent                                    |
| API Gateway tách riêng                                     | Xác thực, rate limit, logging ở một chỗ                                                | Thêm một thành phần phải vận hành                                        |
| Temporal điều phối thay cho chuỗi service qua broker       | Có sẵn retry, resume, chờ duyệt dài, xem trạng thái job                                | Vận hành thêm cụm Temporal                                               |
| Gộp thành 2 phase lớn                                      | Khớp với 2 điểm con người duyệt                                                        | Logic bên trong phase phức tạp hơn                                       |
| Chỉ module Project gọi workflow                            | Một chủ sở hữu duy nhất cho job                                                        | Module lớn dần, có thể tách thành Job module                             |
| RabbitMQ cho event sau mỗi phase                           | Lưu lượng nhỏ, một nơi nhận; vận hành nhẹ hơn Kafka, có sẵn retry và dead-letter queue | Không lưu lâu và phát lại event như Kafka; phải xử lý message giao trùng |
| Giữ Confluence, Jira, GitHub làm external services         | Đội giữ nguyên tool, không phải di chuyển dữ liệu                                      | Phụ thuộc API và quyền OAuth của từng tool                               |
| Tách agent runtime khỏi sandbox                            | Code do AI sinh chạy cô lập, không chạm khoá API                                       | Tốn tài nguyên tạo sandbox mỗi job                                       |
| Agent gọi tool qua MCP                                     | Viết tích hợp một lần, agent nào cũng dùng được                                        | Thêm MCP server phải duy trì                                             |
| LLM gateway đứng trước model                               | Đổi model không sửa code agent, chia GPU công bằng                                     | Thêm một bước trung gian                                                 |
| Model self-host                                            | Dữ liệu không rời hạ tầng nội bộ                                                       | Tự lo GPU; model mở yếu hơn ở gọi tool                                   |
| Một database, mỗi module một schema                        | Ít vận hành, vẫn giữ ranh giới dữ liệu giữa các module                                 | Module không truy vấn chéo schema; tách database khi tách service        |

#### Modular monolith cho nghiệp vụ, phần agent chạy tách riêng

Phần nghiệp vụ (User / Org, Project, Connection, Notification) chạy chung một ứng dụng, chia module rõ ràng. Agent runtime, sandbox, LLM gateway, model và Temporal chạy tách riêng vì cách vận hành khác hẳn.

- Nhiều phòng ban cùng dùng không đòi hỏi tách service: request nghiệp vụ nhỏ, scale bằng cách chạy nhiều instance sau load balancer. Phần nặng (agent, sandbox, GPU) đã tách sẵn.

- Microservices chủ yếu giải bài toán nhiều đội cùng phát triển và deploy độc lập. Với một đội xây hệ thống, chi phí vận hành lớn hơn lợi ích.

- Mỗi module có schema riêng và chỉ gọi module khác qua interface, nên tách thành service sau này không phải viết lại.

- Phân tách theo phòng ban (org_id, phân quyền, hạn mức GPU) là tính năng của hệ thống, không phụ thuộc cách chia service.

Những thành phần bắt buộc chạy tách riêng:

| Thành phần                  | Vì sao tách                                                                               |
|-----------------------------|-------------------------------------------------------------------------------------------|
| Agent runtime, Sandbox pool | Chạy lâu, tốn CPU, RAM, tăng giảm theo số job; chạy chung với backend sẽ làm chậm web app |
| Sandbox                     | Chạy code do AI sinh, phải cô lập khỏi nơi giữ token và dữ liệu                           |
| LLM gateway, Model SelfHost | Cần GPU, cách scale và giới hạn tải khác hẳn                                              |
| Temporal                    | Hệ thống có sẵn, có database riêng                                                        |

Các kiến trúc khác đã cân nhắc:

| Kiến trúc                                         | Điểm mạnh                                      | Vì sao không chọn                                                                                                                     |
|---------------------------------------------------|------------------------------------------------|---------------------------------------------------------------------------------------------------------------------------------------|
| Microservices cho nghiệp vụ                       | Deploy, scale từng service độc lập; cô lập lỗi | Nhiều deployment, nhiều database, không có transaction chung, cần tracing xuyên service; lợi ích chỉ rõ khi nhiều đội cùng phát triển |
| Monolith không chia module                        | Đơn giản nhất lúc đầu                          | Code dính chặt, khó tách khi cần scale hoặc giao cho đội khác                                                                         |
| Serverless (function)                             | Không lo server, trả tiền theo lần chạy        | Giới hạn thời gian chạy, không hợp job agent kéo dài hàng giờ và GPU self-host                                                        |
| Chuỗi service qua event, không có workflow engine | Các phần ghép lỏng với nhau                    | Phải tự xây theo dõi trạng thái, chờ duyệt, retry (xem quyết định về Temporal)                                                        |
| Một agent làm toàn bộ, không có workflow cố định  | Dựng nhanh                                     | Khó kiểm soát, khó debug, không có điểm duyệt rõ; model self-host càng yếu ở tác vụ dài                                               |

Tách một module thành service riêng khi:

- Nhiều đội cùng phát triển và cần deploy độc lập.

- Một module có tải hoặc yêu cầu khác hẳn, ví dụ Notification phải gửi rất nhiều thông báo.

- Yêu cầu tuân thủ buộc tách dữ liệu một số phòng ban về hạ tầng.

#### Agent chỉ làm phần cần suy luận

- Tài khoản, dự án, kết nối, thông báo là logic tất định: viết bằng code thường thì nhanh, rẻ và test được.

- Agent chỉ đảm nhận việc cần suy luận: phân tích yêu cầu, thiết kế, chia task, viết code.

- Việc lặp lại như đẩy tài liệu lên Confluence hay tạo task trên Jira do code tích hợp làm, không giao agent.

#### API Gateway tách riêng

- Client không gọi thẳng backend; mọi request và response đi qua gateway.

- Xác thực JWT một lần ở gateway; backend tự kiểm tra token, không gọi lại module User cho mỗi request.

- Ngoại lệ: file lớn tải qua pre-signed URL từ object storage.

#### Temporal điều phối thay cho chuỗi service qua broker

- Một job AIDLC chạy hàng giờ, có vòng lặp và có bước chờ người duyệt nhiều giờ.

- Phương án đã cân nhắc: mỗi phase là một service, nói chuyện qua message broker. Cách này không mất dữ liệu, nhưng phải tự xây phần theo dõi trạng thái, timer chờ duyệt, vòng lặp quay lui và hủy job.

- Temporal lưu lịch sử từng bước: worker sập thì chạy tiếp từ đúng bước đang dở.

- Code workflow phải tất định; mọi lời gọi LLM, tool, I/O nằm trong activity.

#### Gộp thành 2 phase lớn

- Requirement Gathering gồm làm rõ yêu cầu và thiết kế; Development gồm code và test.

- Mỗi phase kết thúc ở một điểm con người duyệt: duyệt tài liệu trên Confluence, review PR trên GitHub.

- Vòng lặp ngắn trong phase (code rồi test) do agent tự xử lý; vòng lặp giữa các phase do Temporal xử lý.

#### Chỉ module Project gọi workflow

- Một lần chạy AIDLC thuộc về một dự án, nên module Project giữ Temporal client.

- Module Project start workflow (dùng job id làm workflow id để không chạy trùng), gửi signal khi người dùng duyệt hoặc hủy, query trạng thái.

- Khi phần quản lý job lớn dần, tách thành Job module riêng, sau đó có thể tách thành service.

#### RabbitMQ cho event sau mỗi phase

- Requirement Gathering phát requirement_gathering.completed, Development phát development.completed; module Notification consume để báo người duyệt.

- Chọn RabbitMQ vì lưu lượng nhỏ (vài event mỗi job) và hiện chỉ có một nơi nhận. RabbitMQ có sẵn ack, retry và dead-letter queue, vận hành nhẹ hơn Kafka nhiều.

- Vẫn giữ broker thay vì để workflow gọi thẳng Notification: workflow không cần biết ai nhận event; sau này thêm nơi nhận chỉ cần gắn thêm queue.

- Publish là activity cuối phase để được retry; payload mang project id, job id, link tài liệu; consumer xử lý idempotent vì message có thể giao trùng.

| Phương án đã cân nhắc                  | Vì sao không chọn                                                                                          |
|----------------------------------------|------------------------------------------------------------------------------------------------------------|
| Kafka                                  | Mạnh khi lưu lượng lớn, nhiều consumer, cần phát lại event; thừa với nhu cầu hiện tại và vận hành nặng hơn |
| Activity gọi thẳng module Notification | Ít thành phần nhất, nhưng workflow phụ thuộc Notification, thêm nơi nhận phải sửa workflow                 |
| Queue trong PostgreSQL (outbox)        | Không thêm hệ thống, nhưng phải tự lo retry và dead-letter                                                 |

Chuyển sang Kafka khi cần phát lại event, có nhiều hệ thống cùng đọc một luồng event, hoặc lưu lượng tăng lớn.

#### Giữ Confluence, Jira, GitHub làm external services

- Đội không phải đổi tool hay di chuyển dữ liệu; người duyệt làm việc trên giao diện quen thuộc.

- Module Connection lưu kết nối OAuth; token nằm trong secret vault với quyền tối thiểu.

- Agent không có quyền merge PR; merge luôn do con người.

#### Tách agent runtime khỏi sandbox

- Agent runtime chạy vòng lặp agent, giữ khoá API: đây là phần được tin cậy.

- Code do AI sinh có thể lỗi hoặc bị prompt injection, nên chỉ chạy trong sandbox cô lập: filesystem riêng, giới hạn CPU, RAM, mạng, hủy sau khi xong.

- Số agent trong Agent pool linh hoạt; thêm agent không đổi kiến trúc.

#### Agent gọi tool qua MCP

- MCP là chuẩn chung để agent gọi tool; tích hợp Confluence, Jira, GitHub viết một lần.

- Bước tất định gọi API trực tiếp; agent gọi qua MCP khi tự quyết lúc nào cần, ví dụ tìm thêm tài liệu cũ.

#### LLM gateway đứng trước model

- Agent gọi một API chung; đổi hoặc thêm model chỉ cần cấu hình gateway.

- GPU self-host có năng lực cố định, nên gateway xếp hàng request và giới hạn số request đồng thời.

- Usage metering ghi token và thời gian GPU theo user và job.

#### Model self-host

- Yêu cầu, thiết kế và code không gửi ra nhà cung cấp bên ngoài.

- Model mở thường yếu hơn ở gọi tool và tác vụ nhiều bước, nên harness phải chặt hơn: ép output theo JSON schema, chia bước nhỏ, kiểm tra kỹ output.

- Có thể kiểm chứng quy trình bằng model cloud trước, rồi chuyển sang model local qua gateway mà không sửa code agent.

#### Một database, mỗi module một schema

- Backend dùng một database; module User, Project, Connection, Notification mỗi module một schema riêng. Temporal có database riêng.

- Module chỉ đọc schema của mình; cần dữ liệu module khác thì gọi qua interface hoặc nhận qua event, không truy vấn chéo schema.

- Nhờ vậy khi tách một module thành service, schema của nó chuyển sang database riêng mà không phải sửa module khác.

### Giao thức giao tiếp

| Kết nối                                 | Giao thức                    |
|-----------------------------------------|------------------------------|
| User ↔ API Gateway                      | REST                         |
| API Gateway ↔ Backend                   | REST                         |
| Module Project → Workflow               | gRPC (Temporal SDK)          |
| Workflow → Agent runtime                | Temporal task queue          |
| Workflow ↔ Confluence, Jira             | REST + OAuth 2.0             |
| Development → GitHub                    | Git over HTTPS + REST        |
| Phase → Event bus → module Notification | RabbitMQ (AMQP), bất đồng bộ |
| Agent pool → Sandbox                    | Exec API                     |
| Agent → External services               | MCP                          |
| Agent runtime → LLM gateway → Model     | OpenAI API                   |

## Phần 3: Workflow mới

Sau khi đưa AIDLC vào sử dụng, con người chỉ nhập ý định và duyệt ở hai điểm; agent soạn tài liệu, tạo task và viết code. Tài liệu vẫn nằm trên Confluence, task trên Jira, code trên GitHub.

![workflow AIDLC · 2 phase, 2 điểm duyệt](images/workflow-aidlc.png)

workflow AIDLC · 2 phase, 2 điểm duyệt

Tài liệu chưa ổn thì quay lại góp ý; Pull Request chưa ổn thì bắt đầu cycle mới từ đầu.

1.  **Nhập ý định.** Người dùng mô tả phần mềm cần xây trên web app. Module Project tạo job và start workflow.

2.  **Requirement Gathering.** Agent đọc tài liệu đầu vào trên Confluence, viết tài liệu yêu cầu và thiết kế rồi đẩy lên Confluence, sau đó tạo epic và task trên Jira. Kết thúc phase, workflow phát event để Notification báo người duyệt.

3.  **Duyệt tài liệu.** Người duyệt đọc tài liệu trên Confluence. Chưa ổn thì góp ý trên web app, agent sửa và đẩy lại. Ổn thì duyệt, workflow chuyển sang Development.

4.  **Development.** Agent lấy lần lượt từng task trên Jira, code và test trong sandbox cho tới khi đạt, push code và mở Pull Request trên GitHub. Kết thúc phase, workflow phát event báo reviewer.

5.  **Review Pull Request.** Reviewer review trên GitHub. Ổn thì merge. Chưa ổn thì bắt đầu một cycle mới với yêu cầu đã điều chỉnh.

### Thay đổi so với quy trình hiện tại

| Việc                            | Hiện tại                       | Với AIDLC                                          |
|---------------------------------|--------------------------------|----------------------------------------------------|
| Soạn tài liệu yêu cầu, thiết kế | Product owner, nhóm phát triển | Agent soạn, con người duyệt                        |
| Chia task trên Jira             | Cả nhóm trong sprint planning  | Agent tạo epic và task                             |
| Code, test                      | Nhóm phát triển                | Agent, chạy trong sandbox                          |
| Mở Pull Request                 | Nhóm phát triển                | Agent                                              |
| Review, merge                   | Nhóm phát triển                | Con người                                          |
| Theo dõi tiến độ                | Daily scrum                    | Web app cập nhật realtime, thông báo khi cần duyệt |
