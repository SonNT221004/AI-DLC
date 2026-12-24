#!/usr/bin/env bash
# Smoke test M6: event worker → RabbitMQ → notification (docker compose đang chạy, có worker):
#   1. Requirement Gathering xong → worker publish requirement_gathering.completed → admin có notification.
#   2. Gửi lại đúng message đó (cùng message-id) qua RabbitMQ management API → không thêm notification.
#   3. Dừng backend (consumer) → job chạy Construction → event development.completed nằm chờ trong queue
#      notification.events (durable) → bật lại backend → notification đến.
#   4. In thống kê queue (notification.events, .retry, .dlq).
# Cần: curl, python, docker compose. Dùng: bash scripts/smoke-m6.sh
set -euo pipefail
export PYTHONIOENCODING=utf-8

BASE=${BASE:-http://localhost:8080}
MQ=${MQ:-http://localhost:15672}
MQ_AUTH=${MQ_AUTH:-aidlc:aidlc}
COMPOSE=(docker compose -f "$(dirname "$0")/../infra/docker-compose.yml")
PY=""; for c in python3 python; do if command -v "$c" >/dev/null && "$c" -c "import json" >/dev/null 2>&1; then PY=$c; break; fi; done; [ -n "$PY" ] || { echo "cần python"; exit 1; }

j() { "$PY" -c "import sys,json; d=json.load(sys.stdin); print(eval('d'+sys.argv[1]))" "$1"; }
step() { printf '\n== %s\n' "$*"; }
api() {
  local out code
  out=$(curl -sS -w '\n%{http_code}' "$@")
  code=${out##*$'\n'}; out=${out%$'\n'*}
  if [ "$code" -ge 400 ]; then echo "HTTP $code: $out" >&2; exit 1; fi
  printf '%s' "$out"
}
queue_stats() {
  for q in notification.events notification.events.retry notification.events.dlq; do
    curl -fsS -u "$MQ_AUTH" "$MQ/api/queues/%2F/$q" | "$PY" -c "
import sys,json; d=json.load(sys.stdin)
print('  %-28s messages=%-3s consumers=%s' % (d['name'], d.get('messages', 0), d.get('consumers', 0)))"
  done
}

SUFFIX=$RANDOM$RANDOM
EMAIL="admin$SUFFIX@example.com"
login() {
  TOKEN=$(api -X POST "$BASE/api/auth/token" -H 'Content-Type: application/json' \
    -d "{\"email\":\"$EMAIL\",\"password\":\"password-123\"}" | j "['accessToken']")
  AUTH=(-H "Authorization: Bearer $TOKEN" -H 'Content-Type: application/json')
}

step "signup + token + kết nối fake"
ORG=$(api -X POST "$BASE/api/signup" -H 'Content-Type: application/json' \
  -d "{\"orgName\":\"Acme $SUFFIX\",\"email\":\"$EMAIL\",\"displayName\":\"Admin\",\"password\":\"password-123\"}" | j "['orgId']")
login
USER_ID=$(api "$BASE/api/me" "${AUTH[@]}" | j "['userId']")
for P in ATLASSIAN GITHUB; do
  URL=$(api -X POST "$BASE/api/orgs/$ORG/connections/$P/authorize" "${AUTH[@]}" | j "['authorizationUrl']")
  CALLBACK=$(curl -fsS -o /dev/null -w '%{redirect_url}' "$URL")
  curl -fsS "$CALLBACK" >/dev/null
done

step "project + start job"
PROJECT=$(api -X POST "$BASE/api/orgs/$ORG/projects" "${AUTH[@]}" -d "{
  \"name\":\"shop-$SUFFIX\",\"repository\":{\"owner\":\"acme\",\"name\":\"shop-$SUFFIX\",\"baseBranch\":\"main\"},
  \"confluenceSpace\":\"SHOP\",\"jiraProjectKey\":\"SHOP\",\"hasUi\":true,\"modifyExistingOnly\":false,\"hasPublicApi\":true}" | j "['id']")
JOB=$(api -X POST "$BASE/api/orgs/$ORG/projects/$PROJECT/jobs" "${AUTH[@]}" \
  -d '{"intent":"Online book shop","inputDocuments":[]}' | j "['id']")
echo "org=$ORG project=$PROJECT job=$JOB"

# Số notification của job có eventType cho trước (của user đang đăng nhập).
count_notifications() {
  api "$BASE/api/orgs/$ORG/notifications?limit=200" "${AUTH[@]}" | "$PY" -c "
import sys,json; print(sum(1 for n in json.load(sys.stdin) if n['jobId']=='$JOB' and n['eventType']=='$1'))"
}
wait_notification() {
  for _ in $(seq 1 "${2:-120}"); do
    [ "$(count_notifications "$1")" -ge 1 ] && return 0
    sleep 1
  done
  echo "timeout chờ notification $1" >&2; exit 1
}
show_notifications() {
  api "$BASE/api/orgs/$ORG/notifications?limit=200" "${AUTH[@]}" | "$PY" -c "
import sys,json
for n in json.load(sys.stdin):
    if n['jobId']=='$JOB': print('  -', n['eventType'], '|', n['title'], '|', n['link'])"
}

step "1. Requirement Gathering xong → notification requirement_gathering.completed"
wait_notification requirement_gathering.completed 180
show_notifications

step "2. gửi trùng message (message-id = $JOB:requirement_gathering.completed:1) qua RabbitMQ"
BODY=$("$PY" -c "
import json,datetime
event={'eventId':'$JOB:requirement_gathering.completed:1','type':'requirement_gathering.completed','orgId':'$ORG',
       'projectId':'$PROJECT','jobId':'$JOB','cycle':1,'requestedBy':'$USER_ID','links':None,
       'detail':'duplicate (smoke-m6)','occurredAt':datetime.datetime.now(datetime.timezone.utc).isoformat()}
print(json.dumps({'properties':{'message_id':event['eventId'],'content_type':'application/json','delivery_mode':2},
                  'routing_key':'requirement_gathering.completed','payload':json.dumps(event),'payload_encoding':'string'}))")
curl -fsS -u "$MQ_AUTH" -H 'Content-Type: application/json' -X POST \
  "$MQ/api/exchanges/%2F/aidlc.events/publish" -d "$BODY" | "$PY" -c "import sys,json; print('  routed:', json.load(sys.stdin)['routed'])"
sleep 5
N=$(count_notifications requirement_gathering.completed)
echo "  notification requirement_gathering.completed của job: $N"
[ "$N" = 1 ] || { echo "message trùng tạo thêm notification" >&2; exit 1; }

step "3. duyệt tài liệu, dừng backend (consumer) trong lúc Construction chạy"
api -X POST "$BASE/api/orgs/$ORG/jobs/$JOB/approve" "${AUTH[@]}" -d '{"documentRevision":0,"comment":"ok"}' >/dev/null
"${COMPOSE[@]}" stop backend >/dev/null 2>&1
echo "  backend đã dừng; chờ worker publish development.completed vào queue"
for i in $(seq 1 240); do
  M=$(curl -fsS -u "$MQ_AUTH" "$MQ/api/queues/%2F/notification.events" | j "['messages']")
  [ "$M" -ge 1 ] && break
  [ "$i" = 240 ] && { echo "không thấy message trong queue" >&2; "${COMPOSE[@]}" start backend; exit 1; }
  sleep 1
done
queue_stats

step "bật lại backend → consumer lấy message đang chờ"
"${COMPOSE[@]}" start backend >/dev/null 2>&1
for _ in $(seq 1 90); do
  curl -fsS "$BASE/api/auth/jwks.json" >/dev/null 2>&1 && break
  sleep 2
done
login
wait_notification development.completed 120
show_notifications

step "4. thống kê queue"
# Management API cập nhật số liệu theo chu kỳ (~5 giây).
sleep 6
queue_stats
echo; echo "OK"
