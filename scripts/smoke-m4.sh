#!/usr/bin/env bash
# Smoke test M4 qua gateway (docker compose đang chạy, có worker):
#   signup → kết nối fake → project → start job → workflow chạy 0.1–2.8 (StubAgentRunner)
#   → chờ duyệt (tài liệu lên Confluence fake, epic/task lên Jira fake) → góp ý 2.3 → bản 1
#   → duyệt nhầm bản 0 bị bỏ qua → duyệt bản 1 → CONSTRUCTION (M5 chưa có) → hủy → CANCELLED.
# Cần: curl, python. Dùng: bash scripts/smoke-m4.sh
set -euo pipefail
export PYTHONIOENCODING=utf-8

BASE=${BASE:-http://localhost:8080}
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

step "project + start job"
PROJECT=$(api -X POST "$BASE/api/orgs/$ORG/projects" "${AUTH[@]}" -d "{
  \"name\":\"shop-$SUFFIX\",\"repository\":{\"owner\":\"acme\",\"name\":\"shop-$SUFFIX\",\"baseBranch\":\"main\"},
  \"confluenceSpace\":\"SHOP\",\"jiraProjectKey\":\"SHOP\",\"hasUi\":true,\"modifyExistingOnly\":false,\"hasPublicApi\":true}" | j "['id']")
JOB=$(api -X POST "$BASE/api/orgs/$ORG/projects/$PROJECT/jobs" "${AUTH[@]}" \
  -d '{"intent":"Online book shop","inputDocuments":[]}' | j "['id']")
echo "project=$PROJECT job=$JOB  (Temporal UI: http://localhost:8233/namespaces/default/workflows/$JOB)"

# Chờ tới khi điều kiện python (trên JobView d) đúng, tối đa 120 giây.
wait_for() {
  local cond=$1 view
  for _ in $(seq 1 120); do
    view=$(api "$BASE/api/orgs/$ORG/jobs/$JOB" "${AUTH[@]}")
    if echo "$view" | "$PY" -c "import sys,json; d=json.load(sys.stdin); sys.exit(0 if ($cond) else 1)"; then
      printf '%s' "$view"; return 0
    fi
    sleep 1
  done
  echo "timeout chờ: $cond; view cuối: $view" >&2; exit 1
}
show() {
  "$PY" -c "
import sys,json; d=json.load(sys.stdin); l=d.get('live') or {}
print('state', d['state'], '| phase', d['phase'], '| revision', d['documentRevision'])
print('completed', l.get('completedSteps'), '| skipped', l.get('skippedSteps'))
print('units', [u['unitId'] for u in l.get('units', [])])
ln=d.get('links') or {}
print('confluence pages', len(ln.get('confluencePages', {})), '| jira epic', ln.get('jiraEpic'), '| tasks', ln.get('jiraTasks'))"
}

step "Requirement Gathering → chờ duyệt"
wait_for "d['state']=='AWAITING_DOCUMENT_APPROVAL'" | show

step "góp ý bước 2.3 → chạy lại 2.3..2.8, bản tài liệu 1"
api -X POST "$BASE/api/orgs/$ORG/jobs/$JOB/changes" "${AUTH[@]}" \
  -d '{"feedback":"Add cash on delivery","targetSteps":["2.3"],"documentRevision":0}' >/dev/null
wait_for "d['state']=='AWAITING_DOCUMENT_APPROVAL' and d['documentRevision']==1" | show

step "phiên bản tài liệu (requirements.md có v1, v2; intent-statement.md chỉ v1)"
api "$BASE/api/orgs/$ORG/jobs/$JOB/documents" "${AUTH[@]}" | "$PY" -c "
import sys,json
docs=json.load(sys.stdin)
for p in ['aidlc-docs/inception/requirements.md','aidlc-docs/ideation/intent-statement.md']:
    print(' ', p, sorted(x['version'] for x in docs if x['path']==p))
print('  tổng', len(docs), 'phiên bản')"

step "duyệt bản 1"
api -X POST "$BASE/api/orgs/$ORG/jobs/$JOB/approve" "${AUTH[@]}" -d '{"documentRevision":1,"comment":"ok"}' >/dev/null
wait_for "d['state']=='CONSTRUCTION'" | show

step "hủy job"
api -X POST "$BASE/api/orgs/$ORG/jobs/$JOB/cancel" "${AUTH[@]}" -d '{"reason":"smoke done"}' >/dev/null
wait_for "d['state']=='CANCELLED'" | show

step "lịch sử job"
api "$BASE/api/orgs/$ORG/jobs/$JOB/history" "${AUTH[@]}" | "$PY" -c "
import sys,json; [print(' -',h['kind'],h['actor'],h['detail']) for h in json.load(sys.stdin)]"
echo; echo "OK"
