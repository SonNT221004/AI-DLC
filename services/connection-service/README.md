# connection-service

Kết nối OAuth 2.0 tới Atlassian (Confluence + Jira) và GitHub App, viết bằng FastAPI + SQLAlchemy async.
Token lưu trong SecretStore; database chỉ giữ đường dẫn tham chiếu.

Đây là bản Python của module `backend/.../connection` (Java), giữ nguyên REST API, bảng và định dạng
secret. **Hiện service chạy độc lập:** gateway và backend vẫn dùng bản Java.

## Chạy local

Cần Python 3.13 và Postgres (`docker compose -f infra/docker-compose.yml up -d postgres` ở gốc repo).
Trong `services/connection-service`:

```powershell
python -m venv .venv
.venv\Scripts\activate          # Linux/macOS: source .venv/bin/activate
pip install -e ".[dev]"

# Mặc định là 8080 (gateway), sẽ dẫn callback sang bản Java
$env:AIDLC_CONNECTIONS_PUBLIC_BASE_URL = "http://localhost:8083"
alembic upgrade head
python -m connection.main       # cổng 8083, tài liệu API ở /docs
```

JWT do backend Java phát, nên cần backend đang chạy ở cổng 8081 để lấy khóa công khai (JWKS).
Không muốn bật backend thì đặt `AIDLC_JWT_PUBLIC_KEY` và tự ký token (RS256, `iss=aidlc`, claim
`sub`, `org`, `role`, `exp`).

Docker: `docker build -t aidlc/connection:dev .` Container tự chạy migration khi khởi động.

## Test

```
pytest
```

Cần Docker (Testcontainers chạy Postgres thật). Atlassian, GitHub và Vault được giả lập HTTP.

## API

| Endpoint | Quyền |
|---|---|
| `GET /api/orgs/{org}/connections` | mọi thành viên |
| `POST /api/orgs/{org}/connections/{ATLASSIAN\|GITHUB}/authorize` | ADMIN |
| `DELETE /api/orgs/{org}/connections/{ATLASSIAN\|GITHUB}` | ADMIN |
| `GET /api/connections/oauth/callback` | công khai, xác thực bằng `state` dùng một lần |
| `GET /api/connections/oauth/fake/authorize` | công khai, chỉ có ở mode `fake` |
| `GET /health` | công khai; 503 khi không kết nối được database |

## Biến môi trường

| Biến | Mặc định | Ý nghĩa |
|---|---|---|
| `CONNECTION_DB_URL` | `postgresql+asyncpg://aidlc:aidlc@localhost:5432/aidlc` | Database |
| `CONNECTION_HOST`, `CONNECTION_PORT` | `0.0.0.0`, `8083` | Địa chỉ lắng nghe |
| `AIDLC_JWKS_URI` | `http://localhost:8081/api/auth/jwks.json` | Khóa công khai để verify JWT |
| `AIDLC_JWT_PUBLIC_KEY` | | PEM; có thì dùng thay JWKS |
| `AIDLC_CONNECTIONS_MODE` | `fake` | `real` để gọi Atlassian và GitHub thật |
| `AIDLC_CONNECTIONS_PUBLIC_BASE_URL` | `http://localhost:8080` | URL trình duyệt gọi tới, dùng dựng callback |
| `AIDLC_CONNECTIONS_STATE_TTL` | `PT10M` | Hạn của `state` |
| `ATLASSIAN_CLIENT_ID`, `ATLASSIAN_CLIENT_SECRET` | | Bắt buộc ở mode `real` |
| `GITHUB_APP_CLIENT_ID`, `GITHUB_APP_CLIENT_SECRET` | | Bắt buộc ở mode `real` |
| `AIDLC_SECRETS_BACKEND` | `local` | `vault`, `local` (file mã hóa) hoặc `memory` (test) |
| `VAULT_URI`, `VAULT_TOKEN` | `http://localhost:8200` | Khi dùng `vault` |
| `AIDLC_SECRETS_LOCAL_DIRECTORY`, `AIDLC_SECRETS_LOCAL_KEY` | `.secrets`, tự sinh | Khi dùng `local`. Muốn worker Java đọc được thì hai bên phải dùng chung thư mục và khóa |

## Khác bản Java

- `state` bị xóa và commit trước khi gọi provider: callback đồng thời chỉ một bên thành công, và
  `state` luôn mất hiệu lực dù bước sau lỗi.
- Mode `real` mà thiếu hoặc rỗng client id/secret thì không khởi động.
- Lỗi từ provider chỉ báo mã HTTP, không kèm nội dung phản hồi.
- Không ghi access log, vì URL callback chứa `code` và `state`.
