#!/usr/bin/env bash
# Smoke test M8 qua gateway (docker compose đang chạy, có worker):
#   1. JWT ở gateway: không token / token giả / token hết hạn → 401 từ gateway (backend không thấy request).
#   2. X-Request-Id: giữ id client gửi, sinh id khi không có.
#   3. Webhook GitHub đi qua không cần JWT; backend tự verify HMAC.
#   4. Pre-signed URL: chạy job tới lúc chờ duyệt tài liệu → lấy link tài liệu → tải thẳng từ S3 (SeaweedFS)
#      không cần token; sửa chữ ký → bị từ chối.
#   5. CORS preflight.
#   6. Rate limit: /api/auth/token dồn dập → 429.
# Cần: curl, python, openssl. Dùng: bash scripts/smoke-m8.sh
set -euo pipefail
export PYTHONIOENCODING=utf-8

BASE=${BASE:-http://localhost:8080}
WEBHOOK_SECRET=${WEBHOOK_SECRET:-dev-webhook-secret}
PY=""; for c in python3 python; do if command -v "$c" >/dev/null && "$c" -c "import json" >/dev/null 2>&1; then PY=$c; break; fi; done; [ -n "$PY" ] || { echo "cần python"; exit 1; }

j() { "$PY" -c "import sys,json; d=json.load(sys.stdin); print(eval('d'+sys.argv[1]))" "$1"; }
step() { printf '\n== %s\n' "$*"; }
fail() { echo "FAIL: $*" >&2; exit 1; }
api() {
  local out code
  out=$(curl -sS -w '\n%{http_code}' "$@")
  code=${out##*$'\n'}; out=${out%$'\n'*}
  if [ "$code" -ge 400 ]; then echo "HTTP $code: $out" >&2; exit 1; fi
  printf '%s' "$out"
}
# status <curl args...> → in mã HTTP
status() { curl -s -o /dev/null -w '%{http_code}' "$@"; }

SUFFIX=$RANDOM$RANDOM
EMAIL="admin$SUFFIX@example.com"

step "signup + token + kết nối fake"
ORG=$(api -X POST "$BASE/api/signup" -H 'Content-Type: application/json' \
  -d "{\"orgName\":\"Acme $SUFFIX\",\"email\":\"$EMAIL\",\"displayName\":\"Admin\",\"password\":\"password-123\"}" | j "['orgId']")
TOKEN=$(api -X POST "$BASE/api/auth/token" -H 'Content-Type: application/json' \
  -d "{\"email\":\"$EMAIL\",\"password\":\"password-123\"}" | j "['accessToken']")
AUTH=(-H "Authorization: Bearer $TOKEN" -H 'Content-Type: application/json')
for P in ATLASSIAN GITHUB; do
  URL=$(api -X POST "$BASE/api/orgs/$ORG/connections/$P/authorize" "${AUTH[@]}" | j "['authorizationUrl']")
  CALLBACK=$(curl -fsS -o /dev/null -w '%{redirect_url}' "$URL")
  curl -fsS "$CALLBACK" >/dev/null
done
echo "org=$ORG"

step "JWT ở gateway"
NO_TOKEN=$(curl -s -w ' %{http_code}' "$BASE/api/orgs/$ORG/projects")
echo "không token      → $NO_TOKEN"
[[ "$NO_TOKEN" == *'"error":"unauthorized"'*' 401' ]] || fail "không token phải bị gateway trả 401"
# Token giả: giữ header + payload thật, thay chữ ký.
FORGED="${TOKEN%.*}.$(printf 'forged-signature' | base64 | tr -d '=' | tr '/+' '_-')"
S=$(status "$BASE/api/orgs/$ORG/projects" -H "Authorization: Bearer $FORGED"); echo "chữ ký giả       → $S"; [ "$S" = 401 ] || fail "token giả"
# Payload đổi org/sub (không ký lại): chữ ký không còn khớp.
PAYLOAD=$(printf '{"iss":"aidlc","sub":"x","org":"%s","role":"ADMIN","exp":9999999999}' "$ORG" | base64 | tr -d '=\n' | tr '/+' '_-')
TAMPERED="$(echo "$TOKEN" | cut -d. -f1).$PAYLOAD.$(echo "$TOKEN" | cut -d. -f3)"
S=$(status "$BASE/api/orgs/$ORG/projects" -H "Authorization: Bearer $TAMPERED"); echo "payload bị sửa   → $S"; [ "$S" = 401 ] || fail "payload sửa"
S=$(status "$BASE/api/orgs/$ORG/projects" "${AUTH[@]}"); echo "token thật       → $S"; [ "$S" = 200 ] || fail "token thật"

step "X-Request-Id"
RID=$(curl -s -D - -o /dev/null "$BASE/api/orgs/$ORG/projects" "${AUTH[@]}" -H 'X-Request-Id: smoke-m8-req-1' | tr -d '\r' | sed -n 's/^[Xx]-[Rr]equest-[Ii]d: //p')
echo "client gửi smoke-m8-req-1 → nhận $RID"; [ "$RID" = smoke-m8-req-1 ] || fail "request id không được giữ"
RID=$(curl -s -D - -o /dev/null "$BASE/api/orgs/$ORG/projects" | tr -d '\r' | sed -n 's/^[Xx]-[Rr]equest-[Ii]d: //p')
echo "không gửi (cả khi 401)    → $RID"; [ -n "$RID" ] || fail "thiếu request id"

step "Webhook GitHub không cần JWT (backend verify HMAC)"
BODY='{"zen":"Keep it logically awesome.","hook_id":1}'
SIG="sha256=$(printf '%s' "$BODY" | openssl dgst -sha256 -hmac "$WEBHOOK_SECRET" | sed 's/^.* //')"
OUT=$(curl -s -w ' %{http_code}' -X POST "$BASE/api/webhooks/github" -H 'Content-Type: application/json' \
  -H 'X-GitHub-Event: ping' -H "X-GitHub-Delivery: smoke-$SUFFIX" -H "X-Hub-Signature-256: $SIG" -d "$BODY")
echo "ký đúng  → $OUT"; [[ "$OUT" == *' 202' ]] || fail "webhook ký đúng phải 202"
OUT=$(curl -s -w ' %{http_code}' -X POST "$BASE/api/webhooks/github" -H 'Content-Type: application/json' \
  -H 'X-GitHub-Event: ping' -H "X-GitHub-Delivery: smoke2-$SUFFIX" -H "X-Hub-Signature-256: sha256=00" -d "$BODY")
echo "ký sai   → $OUT  (lỗi do backend trả, không phải gateway)"; [[ "$OUT" == *'invalid webhook signature'*' 401' ]] || fail "webhook ký sai"

step "Job → tài liệu → pre-signed URL"
PROJECT=$(api -X POST "$BASE/api/orgs/$ORG/projects" "${AUTH[@]}" -d "{
  \"name\":\"shop-$SUFFIX\",\"repository\":{\"owner\":\"acme\",\"name\":\"shop-$SUFFIX\",\"baseBranch\":\"main\"},
  \"confluenceSpace\":\"SHOP\",\"jiraProjectKey\":\"SHOP\",\"hasUi\":true,\"modifyExistingOnly\":false,\"hasPublicApi\":true}" | j "['id']")
JOB=$(api -X POST "$BASE/api/orgs/$ORG/projects/$PROJECT/jobs" "${AUTH[@]}" \
  -d '{"intent":"Online book shop","inputDocuments":[]}' | j "['id']")
echo "job=$JOB"
for _ in $(seq 1 180); do
  STATE=$(api "$BASE/api/orgs/$ORG/jobs/$JOB" "${AUTH[@]}" | j "['state']")
  [ "$STATE" = AWAITING_DOCUMENT_APPROVAL ] && break; sleep 1
done
[ "$STATE" = AWAITING_DOCUMENT_APPROVAL ] || fail "job chưa tới chờ duyệt: $STATE"
DOCS=$(api "$BASE/api/orgs/$ORG/jobs/$JOB/documents" "${AUTH[@]}")
echo "$DOCS" | "$PY" -c "import sys,json; d=json.load(sys.stdin); print(len(d), 'tài liệu, ví dụ:', [x['path'] for x in d][:3])"
DOC=$(echo "$DOCS" | "$PY" -c "import sys,json; print(next(x['path'] for x in json.load(sys.stdin) if x['path'].endswith('requirements.md')))")
LINK=$(api -G "$BASE/api/orgs/$ORG/jobs/$JOB/documents/link" --data-urlencode "path=$DOC" "${AUTH[@]}")
URL=$(echo "$LINK" | j "['url']")
echo "$LINK" | "$PY" -c "import sys,json; d=json.load(sys.stdin); print('path', d['path'], '| v', d['version'], '| direct', d['direct'], '| hết hạn', d['expiresAt'])"
echo "url: ${URL:0:110}..."
[ "$(echo "$LINK" | j "['direct']")" = True ] || fail "link phải là pre-signed (direct=true)"
[[ "$URL" == http://localhost:8333/* ]] || fail "link phải trỏ tới S3 public endpoint"
S3_FILE=$(mktemp); API_FILE=$(mktemp); trap 'rm -f "$S3_FILE" "$API_FILE"' EXIT
HDRS=$(curl -s -D - -o "$S3_FILE" "$URL" | tr -d '\r')
S=$(echo "$HDRS" | head -1); echo "tải từ S3 (không token) → $S"; [[ "$S" == *' 200'* ]] || fail "tải pre-signed"
echo "$HDRS" | grep -i '^content-disposition' || fail "thiếu Content-Disposition"
curl -fsS -G "$BASE/api/orgs/$ORG/jobs/$JOB/documents/content" --data-urlencode "path=$DOC" "${AUTH[@]}" -o "$API_FILE"
cmp -s "$S3_FILE" "$API_FILE" || fail "nội dung S3 khác nội dung backend"
echo "nội dung = /documents/content qua backend ($(wc -c <"$S3_FILE") byte): $(head -c 60 "$S3_FILE" | tr '\n' ' ')"
S=$(status "${URL/X-Amz-Signature=/X-Amz-Signature=0}"); echo "sửa chữ ký            → $S"; [ "$S" = 403 ] || fail "chữ ký sửa phải 403"
S=$(status "${URL/requirements.md/requirements-x.md}"); echo "đổi key               → $S"; [ "$S" = 403 ] || fail "đổi key phải 403"
OTHER_EMAIL="other$SUFFIX@example.com"
api -X POST "$BASE/api/signup" -H 'Content-Type: application/json' \
  -d "{\"orgName\":\"Other $SUFFIX\",\"email\":\"$OTHER_EMAIL\",\"displayName\":\"O\",\"password\":\"password-123\"}" >/dev/null
OTHER=$(api -X POST "$BASE/api/auth/token" -H 'Content-Type: application/json' \
  -d "{\"email\":\"$OTHER_EMAIL\",\"password\":\"password-123\"}" | j "['accessToken']")
S=$(status -G "$BASE/api/orgs/$ORG/jobs/$JOB/documents/link" --data-urlencode "path=$DOC" -H "Authorization: Bearer $OTHER")
echo "org khác xin link     → $S"; [ "$S" = 403 ] || [ "$S" = 404 ] || fail "org khác phải bị chặn"
api -X POST "$BASE/api/orgs/$ORG/jobs/$JOB/cancel" "${AUTH[@]}" -d '{"reason":"smoke-m8 xong"}' >/dev/null && echo "đã hủy job"

step "CORS preflight"
S=$(curl -s -o /dev/null -D - -X OPTIONS "$BASE/api/orgs/$ORG/projects" -H 'Origin: http://localhost:3000' \
  -H 'Access-Control-Request-Method: POST' -H 'Access-Control-Request-Headers: authorization,content-type' | tr -d '\r' | grep -i '^access-control-allow-origin' || true)
echo "origin localhost:3000 → $S"; [ -n "$S" ] || fail "CORS preflight"
S=$(status -X OPTIONS "$BASE/api/orgs/$ORG/projects" -H 'Origin: http://evil.example' -H 'Access-Control-Request-Method: POST')
echo "origin lạ             → $S"; [ "$S" = 403 ] || fail "origin lạ phải 403"

step "Rate limit /api/auth/token (theo IP)"
CODES=()
for _ in $(seq 1 20); do
  CODES+=("$(status -X POST "$BASE/api/auth/token" -H 'Content-Type: application/json' -d '{"email":"nobody@example.com","password":"wrong-password"}')")
done
echo "20 lần sai mật khẩu liên tiếp: ${CODES[*]}"
[[ " ${CODES[*]} " == *' 429 '* ]] || fail "phải có 429"
echo "  (401 = backend từ chối mật khẩu; 429 = gateway chặn, không tới backend)"

printf '\nOK: smoke M8 đạt\n'
