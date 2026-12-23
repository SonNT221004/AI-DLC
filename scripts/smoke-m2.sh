#!/usr/bin/env bash
# Smoke test M2 qua gateway (docker compose đang chạy):
#   signup → token → kết nối fake Atlassian + GitHub → tạo project → start job
#   → webhook GitHub (sai chữ ký bị chặn) → publish event RabbitMQ → notification in-app.
# Cần: curl, python3 (đọc JSON). Dùng: bash scripts/smoke-m2.sh
set -euo pipefail

BASE=${BASE:-http://localhost:8080}
RABBIT=${RABBIT:-http://localhost:15672}
WEBHOOK_SECRET=${WEBHOOK_SECRET:-dev-webhook-secret}
PY=""; for c in python3 python; do if command -v "$c" >/dev/null && "$c" -c "import json" >/dev/null 2>&1; then PY=$c; break; fi; done; [ -n "$PY" ] || { echo "cần python"; exit 1; }

j() { "$PY" -c "import sys,json; d=json.load(sys.stdin); print(eval('d'+sys.argv[1]))" "$1"; }
step() { printf '\n== %s\n' "$*"; }
# curl trả body; HTTP >= 400 thì in body lỗi ra stderr và dừng.
api() {
  local out code
  out=$(curl -sS -w '\n%{http_code}' "$@")
  code=${out##*$'\n'}; out=${out%$'\n'*}
  if [ "$code" -ge 400 ]; then echo "HTTP $code: $out" >&2; exit 1; fi
  printf '%s' "$out"
}

SUFFIX=$RANDOM$RANDOM
EMAIL="admin$SUFFIX@example.com"

step "signup + token"
SIGNUP=$(curl -fsS -X POST "$BASE/api/signup" -H 'Content-Type: application/json' \
  -d "{\"orgName\":\"Acme $SUFFIX\",\"email\":\"$EMAIL\",\"displayName\":\"Admin\",\"password\":\"password-123\"}")
ORG=$(echo "$SIGNUP" | j "['orgId']")
TOKEN=$(curl -fsS -X POST "$BASE/api/auth/token" -H 'Content-Type: application/json' \
  -d "{\"email\":\"$EMAIL\",\"password\":\"password-123\"}" | j "['accessToken']")
AUTH=(-H "Authorization: Bearer $TOKEN" -H 'Content-Type: application/json')
echo "org=$ORG"
curl -fsS "$BASE/api/me" "${AUTH[@]}"; echo

step "401 khi không có token"
curl -s -o /dev/null -w '%{http_code}\n' "$BASE/api/me"

for P in ATLASSIAN GITHUB; do
  step "kết nối fake $P (authorize → consent → callback)"
  URL=$(curl -fsS -X POST "$BASE/api/orgs/$ORG/connections/$P/authorize" "${AUTH[@]}" | j "['authorizationUrl']")
  CALLBACK=$(curl -fsS -o /dev/null -w '%{redirect_url}' "$URL")
  curl -fsS "$CALLBACK" | j "['provider'], d['status'], d['secretRef']"
done

step "tạo project + start job (Temporal nhận workflow AidlcJob; worker có ở M4)"
PROJECT=$(api -X POST "$BASE/api/orgs/$ORG/projects" "${AUTH[@]}" -d "{
  \"name\":\"shop-$SUFFIX\",\"repository\":{\"owner\":\"acme\",\"name\":\"shop\",\"baseBranch\":\"main\"},
  \"confluenceSpace\":\"SHOP\",\"jiraProjectKey\":\"SHOP\",\"hasUi\":true,\"modifyExistingOnly\":false,\"hasPublicApi\":true}" | j "['id']")
JOB=$(api -X POST "$BASE/api/orgs/$ORG/projects/$PROJECT/jobs" "${AUTH[@]}" \
  -d '{"intent":"Online shop","inputDocuments":[]}' | j "['id']")
echo "project=$PROJECT job=$JOB"
echo -n "start lần 2 (mong đợi 409): "
curl -s -o /dev/null -w '%{http_code}\n' -X POST "$BASE/api/orgs/$ORG/projects/$PROJECT/jobs" "${AUTH[@]}" -d '{"intent":"x"}'
curl -fsS "$BASE/api/orgs/$ORG/jobs/$JOB" "${AUTH[@]}" | j "['state'], d['cycle']"

step "GitHub webhook"
BODY="{\"action\":\"closed\",\"pull_request\":{\"merged\":false,\"head\":{\"ref\":\"aidlc/$JOB\"}},\"sender\":{\"login\":\"lead\"}}"
echo -n "chữ ký sai (mong đợi 401): "
curl -s -o /dev/null -w '%{http_code}\n' -X POST "$BASE/api/webhooks/github" -H 'Content-Type: application/json' \
  -H 'X-GitHub-Event: pull_request' -H "X-GitHub-Delivery: d-$SUFFIX" -H 'X-Hub-Signature-256: sha256=00' -d "$BODY"
SIG="sha256=$(printf '%s' "$BODY" | openssl dgst -sha256 -hmac "$WEBHOOK_SECRET" | sed 's/^.* //')"
echo -n "chữ ký đúng: "
curl -sS -X POST "$BASE/api/webhooks/github" -H 'Content-Type: application/json' \
  -H 'X-GitHub-Event: pull_request' -H "X-GitHub-Delivery: d-$SUFFIX" -H "X-Hub-Signature-256: $SIG" -d "$BODY"; echo

step "publish event job.blocked lên RabbitMQ → notification in-app"
EVENT_ID="evt-$SUFFIX"
EVENT="{\"eventId\":\"$EVENT_ID\",\"type\":\"job.blocked\",\"orgId\":\"$ORG\",\"projectId\":\"$PROJECT\",\"jobId\":\"$JOB\",\"cycle\":1,\"requestedBy\":null,\"links\":{},\"detail\":\"smoke\",\"occurredAt\":\"2026-01-01T00:00:00Z\"}"
PAYLOAD=$("$PY" -c "import json,sys; print(json.dumps({'properties':{'message_id':sys.argv[2],'content_type':'application/json'},'routing_key':'job.blocked','payload':sys.argv[1],'payload_encoding':'string'}))" "$EVENT" "$EVENT_ID")
for i in 1 2; do   # gửi 2 lần cùng message id → chỉ 1 notification
  curl -fsS -u aidlc:aidlc -X POST "$RABBIT/api/exchanges/%2F/aidlc.events/publish" -H 'Content-Type: application/json' -d "$PAYLOAD"; echo
done
sleep 2
curl -fsS "$BASE/api/orgs/$ORG/notifications" "${AUTH[@]}" | "$PY" -c "
import sys,json; d=json.load(sys.stdin); print(len(d),'notification:'); [print(' -',n['eventType'],'|',n['title']) for n in d]"

step "lịch sử job"
curl -fsS "$BASE/api/orgs/$ORG/jobs/$JOB/history" "${AUTH[@]}" | "$PY" -c "
import sys,json; [print(' -',h['kind'],h['actor'],h['detail']) for h in json.load(sys.stdin)]"
echo; echo "OK"
