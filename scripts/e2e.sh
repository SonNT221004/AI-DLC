#!/usr/bin/env bash
# E2E toàn hệ thống trên docker compose (gateway → backend → Temporal → worker → RabbitMQ → notification):
#   org/user → kết nối fake (OAuth) → project → ý định → Requirement Gathering (12 bước, 2 unit)
#   → notification "tài liệu cần duyệt" → góp ý → chạy lại → duyệt bản 1
#   → Construction: 2 unit theo DAG; stub ép 3.6 lỗi CODE ở lượt đầu → FIX → 3.5a → 3.6 → Cổng G đạt
#   → PR (GitHub fake) → notification "PR cần review"
#   → reviewer "Request changes" trên GitHub fake → webhook (qua gateway, HMAC) → 3.5a → 3.6 → G → PR cập nhật
#   → reviewer merge → webhook → human-signoff + tag → COMPLETED.
#   Song song: SSE /jobs/{id}/events qua gateway ghi lại mọi trạng thái, kết thúc bằng event "end".
#
# Script tạo lại container worker với AIDLC_STUB_FAILURE_PLAN (lỗi cố ý ở 3.6) và trả lại như cũ khi xong.
# Cần: docker compose đang chạy (up -d --build), curl, python. Dùng: bash scripts/e2e.sh
set -euo pipefail
export PYTHONIOENCODING=utf-8

BASE=${BASE:-http://localhost:8080}        # gateway
WORKER=${WORKER:-http://localhost:8082}    # dev endpoint GitHub fake (chỉ chế độ fake)
COMPOSE=(docker compose -f "$(dirname "$0")/../infra/docker-compose.yml")
FAILURE_PLAN='[{"step":"3.6","revision":0,"category":"CODE","unit":"unit-1"}]'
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

SSE_FILE=$(mktemp); SSE_PID=""
cleanup() {
  [ -n "$SSE_PID" ] && kill "$SSE_PID" 2>/dev/null || true
  rm -f "$SSE_FILE"
  if [ -z "${KEEP_WORKER:-}" ]; then
    echo; echo "(trả worker về cấu hình mặc định)"
    "${COMPOSE[@]}" up -d worker >/dev/null 2>&1 || true
  fi
}
trap cleanup EXIT

step "worker với lỗi cố ý: $FAILURE_PLAN"
AIDLC_STUB_FAILURE_PLAN="$FAILURE_PLAN" "${COMPOSE[@]}" up -d worker >/dev/null 2>&1
wait_healthy "$WORKER"; wait_healthy "$BASE"

SUFFIX=$RANDOM$RANDOM
EMAIL="admin$SUFFIX@example.com"
REPO="shop-$SUFFIX"

step "1. org + user + token"
ORG=$(api -X POST "$BASE/api/signup" -H 'Content-Type: application/json' \
  -d "{\"orgName\":\"Acme $SUFFIX\",\"email\":\"$EMAIL\",\"displayName\":\"Admin\",\"password\":\"password-123\"}" | j "['orgId']")
TOKEN=$(api -X POST "$BASE/api/auth/token" -H 'Content-Type: application/json' \
  -d "{\"email\":\"$EMAIL\",\"password\":\"password-123\"}" | j "['accessToken']")
AUTH=(-H "Authorization: Bearer $TOKEN" -H 'Content-Type: application/json')
echo "org=$ORG"

step "2. kết nối Atlassian + GitHub (OAuth fake)"
for P in ATLASSIAN GITHUB; do
  URL=$(api -X POST "$BASE/api/orgs/$ORG/connections/$P/authorize" "${AUTH[@]}" | j "['authorizationUrl']")
  CALLBACK=$(curl -fsS -o /dev/null -w '%{redirect_url}' "$URL")
  curl -fsS "$CALLBACK" >/dev/null
done
api "$BASE/api/orgs/$ORG/connections" "${AUTH[@]}" | "$PY" -c "
import sys,json; [print('  ', c['provider'], c['status']) for c in json.load(sys.stdin)]"

step "3. project + ý định → job"
PROJECT=$(api -X POST "$BASE/api/orgs/$ORG/projects" "${AUTH[@]}" -d "{
  \"name\":\"$REPO\",\"repository\":{\"owner\":\"acme\",\"name\":\"$REPO\",\"baseBranch\":\"main\"},
  \"confluenceSpace\":\"SHOP\",\"jiraProjectKey\":\"SHOP\",\"hasUi\":true,\"modifyExistingOnly\":false,\"hasPublicApi\":true}" | j "['id']")
JOB=$(api -X POST "$BASE/api/orgs/$ORG/projects/$PROJECT/jobs" "${AUTH[@]}" \
  -d '{"intent":"Online book shop: catalog, cart, checkout","inputDocuments":[]}' | j "['id']")
echo "project=$PROJECT job=$JOB"
echo "Temporal UI: http://localhost:8233/namespaces/default/workflows/$JOB"

# SSE qua gateway, chạy nền tới khi server gửi "end".
curl -sN "$BASE/api/orgs/$ORG/jobs/$JOB/events" -H "Authorization: Bearer $TOKEN" -H 'Accept: text/event-stream' >"$SSE_FILE" &
SSE_PID=$!

view() { api "$BASE/api/orgs/$ORG/jobs/$JOB" "${AUTH[@]}"; }
wait_for() {
  local cond=$1 v
  for _ in $(seq 1 "${2:-240}"); do
    v=$(view)
    if echo "$v" | "$PY" -c "import sys,json; d=json.load(sys.stdin); l=d.get('live') or {}; sys.exit(0 if ($cond) else 1)"; then
      printf '%s' "$v"; return 0
    fi
    sleep 1
  done
  echo "timeout chờ: $cond; view cuối: $v" >&2; exit 1
}
show() {
  "$PY" -c "
import sys,json; d=json.load(sys.stdin); l=d.get('live') or {}
print('  state', d['state'], '| phase', d['phase'], '| revision', d['documentRevision'], '| step', d.get('currentStep'))
for u in l.get('units', []):
    print('    unit', u['unitId'], u['stage'], 'lock v%s' % u['lockVersion'], 'dependsOn', u['dependsOn'])
g=l.get('gate') or {}
if g.get('commitSha'): print('    gate passed', g.get('lastPassed'), '| fix rounds', g.get('fixRound'), '| commit', g['commitSha'][:12])
ln=d.get('links') or {}
if ln.get('pullRequestUrl'): print('    PR', ln['pullRequestUrl'])"
}
count_notifications() {
  api "$BASE/api/orgs/$ORG/notifications?limit=200" "${AUTH[@]}" | "$PY" -c "
import sys,json; print(sum(1 for n in json.load(sys.stdin) if n['jobId']=='$JOB' and n['eventType']=='$1'))"
}
wait_notification() {
  for _ in $(seq 1 60); do [ "$(count_notifications "$1")" -ge 1 ] && { echo "  notification $1 ✓"; return 0; }; sleep 1; done
  fail "không có notification $1"
}

step "4. Requirement Gathering → chờ duyệt tài liệu"
wait_for "d['state']=='AWAITING_DOCUMENT_APPROVAL'" | show
wait_notification requirement_gathering.completed
api "$BASE/api/orgs/$ORG/jobs/$JOB" "${AUTH[@]}" | "$PY" -c "
import sys,json; l=json.load(sys.stdin)['live']
print('  completed', len(l['completedSteps']), 'bước:', ' '.join(l['completedSteps']))
print('  skipped', l['skippedSteps'] or '-')"

step "5. góp ý 2.3 → chạy lại 2.3..2.8 → bản tài liệu 1"
api -X POST "$BASE/api/orgs/$ORG/jobs/$JOB/changes" "${AUTH[@]}" \
  -d '{"feedback":"Add cash on delivery","targetSteps":["2.3"],"documentRevision":0}' >/dev/null
wait_for "d['state']=='AWAITING_DOCUMENT_APPROVAL' and d['documentRevision']==1" | show

step "6. duyệt bản 1 → Construction (3.6 lượt đầu lỗi CODE → FIX → 3.5a → 3.6 → G đạt) → PR"
api -X POST "$BASE/api/orgs/$ORG/jobs/$JOB/approve" "${AUTH[@]}" -d '{"documentRevision":1,"comment":"ok"}' >/dev/null
V=$(wait_for "d['state']=='AWAITING_PR_REVIEW'"); echo "$V" | show
FIX=$(echo "$V" | j "['live']['gate']['fixRound']")
[ "$FIX" -ge 1 ] || fail "phải có ít nhất 1 vòng FIX (fixRound=$FIX)"
PR_URL=$(echo "$V" | j "['links']['pullRequestUrl']"); PR=${PR_URL##*/}
SHA1=$(echo "$V" | j "['live']['gate']['commitSha']")
wait_notification development.completed

step "7. reviewer yêu cầu sửa trên GitHub fake → webhook → 3.5a → PR #$PR cập nhật"
api -X POST "$WORKER/dev/fake-github/orgs/$ORG/repos/acme/$REPO/pulls/$PR/request-changes" -H 'Content-Type: application/json' \
  -d '{"actor":"alice","comment":"Validate ISBN on create"}' | "$PY" -c "import sys,json; p=json.load(sys.stdin); print('  PR', p['number'], p['state'])"
V=$(wait_for "d['state']=='AWAITING_PR_REVIEW' and (l.get('gate') or {}).get('commitSha') not in (None, '$SHA1')"); echo "$V" | show
[ "$(echo "$V" | j "['links']['pullRequestUrl']")" = "$PR_URL" ] || fail "phải cập nhật cùng PR"

step "8. reviewer merge PR → webhook → signoff + tag → COMPLETED"
api -X POST "$WORKER/dev/fake-github/orgs/$ORG/repos/acme/$REPO/pulls/$PR/merge" -H 'Content-Type: application/json' \
  -d '{"actor":"alice"}' >/dev/null
V=$(wait_for "d['state']=='COMPLETED'"); echo "$V" | show
TAG=$(echo "$V" | j "['releaseTag']"); [ "$TAG" != None ] || fail "thiếu release tag"
api "$WORKER/dev/fake-github/orgs/$ORG/repos/acme/$REPO/tags/$TAG" | "$PY" -c "import sys,json; t=json.load(sys.stdin); print('  tag', t['tag'], '→', t['sha'][:12])"
api "$BASE/api/orgs/$ORG/jobs/$JOB/documents" "${AUTH[@]}" | "$PY" -c "
import sys,json; docs=json.load(sys.stdin)
s=[x for x in docs if x['path'].endswith('human-signoff.md')]
print('  human-signoff.md', 'v%s' % s[-1]['version'] if s else 'KHÔNG CÓ'); sys.exit(0 if s else 1)" || fail "thiếu human-signoff.md"
api "$WORKER/dev/fake-github/orgs/$ORG/deliveries" | "$PY" -c "
import sys,json; print('  webhook GitHub fake đã giao:', [d['event'] for d in json.load(sys.stdin)])"

step "9. lịch sử job"
api "$BASE/api/orgs/$ORG/jobs/$JOB/history" "${AUTH[@]}" | "$PY" -c "
import sys,json; [print('  -', h['kind'], h['actor'], h['detail'] or '') for h in json.load(sys.stdin)]"

step "10. notification của job"
api "$BASE/api/orgs/$ORG/notifications?limit=200" "${AUTH[@]}" | "$PY" -c "
import sys,json; [print('  -', n['eventType'], '|', n['title']) for n in json.load(sys.stdin) if n['jobId']=='$JOB']"

step "11. SSE (qua gateway)"
for _ in $(seq 1 20); do grep -q '^event:end' "$SSE_FILE" && break; sleep 1; done
grep -q '^event:end' "$SSE_FILE" || fail "SSE không nhận event end"
"$PY" -c "
import sys,json
events=[]; name=None
for line in open(sys.argv[1], encoding='utf-8'):
    line=line.rstrip('\n')
    if line.startswith('event:'): name=line[6:]
    elif line.startswith('data:'): events.append((name, line[5:]))
states=[]; steps=set()
for n,d in events:
    if n=='job':
        v=json.loads(d)
        if not states or states[-1]!=v['state']: states.append(v['state'])
        if v.get('currentStep'): steps.add(v['currentStep'])
print('  event job:', sum(1 for n,_ in events if n=='job'), '| event nghiệp vụ:', [json.loads(d)['type'] for n,d in events if n=='event'])
print('  trạng thái theo thứ tự:', ' → '.join(states))
print('  bước thấy được:', len(steps))
print('  end:', [d for n,d in events if n=='end'][0])" "$SSE_FILE"
grep -q '"state":"COMPLETED"' "$SSE_FILE" || fail "SSE thiếu trạng thái COMPLETED"

printf '\nOK: e2e đạt (job %s COMPLETED, tag %s)\n' "$JOB" "$TAG"
