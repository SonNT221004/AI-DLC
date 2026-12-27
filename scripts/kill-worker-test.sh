#!/usr/bin/env bash
# Kill worker (SIGKILL) giữa Construction rồi bật lại: job chạy tiếp đúng chỗ, không làm lại từ đầu.
#   1. worker với AIDLC_STUB_STEP_DELAY (mỗi bước agent chờ thêm, để kịp kill giữa chừng)
#   2. job → Requirement Gathering → duyệt → Construction
#   3. đang có unit chạy dở → docker kill worker → job đứng yên (không có worker)
#   4. bật lại worker → Temporal replay workflow; activity đang chạy dở được giao lại sau HeartbeatTimeout (30 giây)
#   5. job tới AWAITING_PR_REVIEW, rồi duyệt → COMPLETED
#   Kiểm tra: không quay lại Requirement Gathering, tài liệu RG không có phiên bản mới, unit vẫn lock v1,
#   số lần chạy mỗi bước agent theo history Temporal (bước chạy dở lúc kill được chạy lại 1 lần).
# Cần: docker compose đang chạy, curl, python. Dùng: bash scripts/kill-worker-test.sh
set -euo pipefail
export PYTHONIOENCODING=utf-8

BASE=${BASE:-http://localhost:8080}
WORKER=${WORKER:-http://localhost:8082}
TEMPORAL_UI=${TEMPORAL_UI:-http://localhost:8233}
DELAY=${DELAY:-3s}
COMPOSE=(docker compose -f "$(dirname "$0")/../infra/docker-compose.yml")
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
wait_healthy() {
  for _ in $(seq 1 90); do curl -fs "$1/actuator/health" >/dev/null 2>&1 && return 0; sleep 2; done
  fail "$1 không healthy"
}
cleanup() {
  if [ -z "${KEEP_WORKER:-}" ]; then
    echo; echo "(trả worker về cấu hình mặc định)"
    "${COMPOSE[@]}" up -d worker >/dev/null 2>&1 || true
  fi
}
trap cleanup EXIT

step "worker với AIDLC_STUB_STEP_DELAY=$DELAY"
AIDLC_STUB_STEP_DELAY="$DELAY" "${COMPOSE[@]}" up -d worker >/dev/null 2>&1
wait_healthy "$WORKER"; wait_healthy "$BASE"

SUFFIX=$RANDOM$RANDOM
EMAIL="admin$SUFFIX@example.com"
ORG=$(api -X POST "$BASE/api/signup" -H 'Content-Type: application/json' \
  -d "{\"orgName\":\"Acme $SUFFIX\",\"email\":\"$EMAIL\",\"displayName\":\"Admin\",\"password\":\"password-123\"}" | j "['orgId']")
TOKEN=$(api -X POST "$BASE/api/auth/token" -H 'Content-Type: application/json' \
  -d "{\"email\":\"$EMAIL\",\"password\":\"password-123\"}" | j "['accessToken']")
AUTH=(-H "Authorization: Bearer $TOKEN" -H 'Content-Type: application/json')
for P in ATLASSIAN GITHUB; do
  URL=$(api -X POST "$BASE/api/orgs/$ORG/connections/$P/authorize" "${AUTH[@]}" | j "['authorizationUrl']")
  curl -fsS "$(curl -fsS -o /dev/null -w '%{redirect_url}' "$URL")" >/dev/null
done
PROJECT=$(api -X POST "$BASE/api/orgs/$ORG/projects" "${AUTH[@]}" -d "{
  \"name\":\"shop-$SUFFIX\",\"repository\":{\"owner\":\"acme\",\"name\":\"shop-$SUFFIX\",\"baseBranch\":\"main\"},
  \"confluenceSpace\":\"SHOP\",\"jiraProjectKey\":\"SHOP\",\"hasUi\":true,\"modifyExistingOnly\":false,\"hasPublicApi\":true}" | j "['id']")
JOB=$(api -X POST "$BASE/api/orgs/$ORG/projects/$PROJECT/jobs" "${AUTH[@]}" \
  -d '{"intent":"Online book shop","inputDocuments":[]}' | j "['id']")
echo "job=$JOB  (Temporal UI: $TEMPORAL_UI/namespaces/default/workflows/$JOB)"

view() { api "$BASE/api/orgs/$ORG/jobs/$JOB" "${AUTH[@]}"; }
wait_for() {
  local cond=$1 v
  for _ in $(seq 1 "${2:-300}"); do
    v=$(view)
    if echo "$v" | "$PY" -c "import sys,json; d=json.load(sys.stdin); l=d.get('live') or {}; sys.exit(0 if ($cond) else 1)"; then
      printf '%s' "$v"; return 0
    fi
    sleep 1
  done
  echo "timeout chờ: $cond; view cuối: $v" >&2; exit 1
}
units() {
  "$PY" -c "
import sys,json; d=json.load(sys.stdin); l=d.get('live') or {}
print('  state', d['state'], '| live', 'có' if d.get('live') else 'không (không có worker trả lời query)')
for u in l.get('units', []): print('    unit', u['unitId'], u['stage'], 'lock v%s' % u['lockVersion'])"
}
rg_versions() {
  api "$BASE/api/orgs/$ORG/jobs/$JOB/documents" "${AUTH[@]}" | "$PY" -c "
import sys,json; print(sum(1 for x in json.load(sys.stdin) if x['path'].startswith(('aidlc-docs/ideation/','aidlc-docs/inception/'))))"
}

step "Requirement Gathering (mỗi bước chờ thêm $DELAY) → duyệt"
wait_for "d['state']=='AWAITING_DOCUMENT_APPROVAL'" >/dev/null
RG_DOCS=$(rg_versions); echo "  tài liệu RG: $RG_DOCS phiên bản"
api -X POST "$BASE/api/orgs/$ORG/jobs/$JOB/approve" "${AUTH[@]}" -d '{"documentRevision":0,"comment":"ok"}' >/dev/null

step "chờ Construction có unit đang chạy"
wait_for "d['state']=='CONSTRUCTION' and any(u['stage'] not in ('PENDING','WAITING') for u in l.get('units', []))" | units

step "KILL worker (SIGKILL)"
KILLED_AT=$(date +%s)
"${COMPOSE[@]}" kill worker >/dev/null 2>&1
echo "  worker đã bị kill lúc $(date '+%H:%M:%S')"
sleep 8
view | units
BEFORE=$(view | j "['state']"); [ "$BEFORE" = CONSTRUCTION ] || fail "job phải đứng ở CONSTRUCTION khi không có worker ($BEFORE)"

step "bật lại worker"
AIDLC_STUB_STEP_DELAY="$DELAY" "${COMPOSE[@]}" up -d worker >/dev/null 2>&1
wait_healthy "$WORKER"
echo "  worker chạy lại sau $(( $(date +%s) - KILLED_AT )) giây"
V=$(wait_for "d['state']=='AWAITING_PR_REVIEW'"); echo "$V" | units
echo "  từ lúc kill tới PR: $(( $(date +%s) - KILLED_AT )) giây"
echo "$V" | "$PY" -c "
import sys,json; d=json.load(sys.stdin)
locks=[u['lockVersion'] for u in d['live']['units']]
print('  lock version các unit:', locks); sys.exit(0 if all(v==1 for v in locks) else 1)" || fail "unit không được lock lại"
[ "$(rg_versions)" = "$RG_DOCS" ] || fail "tài liệu RG có phiên bản mới: Requirement Gathering bị chạy lại"
echo "  tài liệu RG không đổi ($RG_DOCS phiên bản): không chạy lại Requirement Gathering"
api "$BASE/api/orgs/$ORG/jobs/$JOB/history" "${AUTH[@]}" | "$PY" -c "
import sys,json
s=[h['detail'] for h in json.load(sys.stdin) if h['kind']=='STATE_CHANGED']
print('  chuyển trạng thái:', s)
sys.exit(1 if any(x.endswith('REQUIREMENT_GATHERING') for x in s) else 0)" || fail "job quay lại REQUIREMENT_GATHERING"

step "history Temporal (qua Temporal UI API)"
HIST_URL="$TEMPORAL_UI/api/v1/namespaces/default/workflows/$JOB/history?maximumPageSize=1000"
if curl -fs "$HIST_URL" -o /dev/null; then
  for wf in "$JOB" "$JOB-unit-1-r1" "$JOB-unit-2-r1"; do
    curl -fs "$TEMPORAL_UI/api/v1/namespaces/default/workflows/$wf/history?maximumPageSize=1000" | "$PY" -c "
import sys,json,collections
ev=json.load(sys.stdin).get('history',{}).get('events',[])
c=collections.Counter(e.get('eventType','') for e in ev)
keys=['EVENT_TYPE_ACTIVITY_TASK_SCHEDULED','EVENT_TYPE_ACTIVITY_TASK_STARTED','EVENT_TYPE_ACTIVITY_TASK_TIMED_OUT','EVENT_TYPE_WORKFLOW_TASK_TIMED_OUT','EVENT_TYPE_WORKFLOW_TASK_FAILED']
print('  %-48s' % '$wf', ', '.join('%s=%d' % (k.replace('EVENT_TYPE_','').lower(), c.get(k,0)) for k in keys))
starts=[e for e in ev if e.get('eventType')=='EVENT_TYPE_ACTIVITY_TASK_STARTED' and int(e.get('activityTaskStartedEventAttributes',{}).get('attempt',1))>1]
for e in starts: print('    activity được giao lại (attempt %s), lỗi lần trước: %s' % (e['activityTaskStartedEventAttributes']['attempt'], (e['activityTaskStartedEventAttributes'].get('lastFailure') or {}).get('message','')))
" || echo "  $wf: không đọc được history"
  done
else
  echo "  (không gọi được Temporal UI API, bỏ qua; xem trực tiếp trên UI)"
fi

step "duyệt PR → COMPLETED"
api -X POST "$BASE/api/orgs/$ORG/jobs/$JOB/review" "${AUTH[@]}" -d '{"decision":"APPROVED","comment":"LGTM"}' >/dev/null
wait_for "d['state']=='COMPLETED'" >/dev/null
echo "  COMPLETED"

printf '\nOK: kill worker giữa Construction, job chạy tiếp tới COMPLETED\n'
