#!/usr/bin/env bash
# Smoke test M5 qua gateway (docker compose đang chạy, có worker):
#   signup → kết nối fake → project → job → Requirement Gathering → duyệt tài liệu
#   → Construction: 2 unit (unit-2 phụ thuộc unit-1), 3.1 ‖ 3.2→3.3 → LOCK → 3.5a ‖ 3.5b → commit
#   → 3.6 → Cổng G → PR (GitHub fake) → review "yêu cầu sửa code" → 3.5a mọi unit → PR cập nhật
#   → review "đổi thiết kế" unit-1 → 3.1 + LOCK v2 → PR cập nhật → duyệt → COMPLETED (signoff + tag).
# Muốn xem vòng FIX: khởi động lại worker với
#   AIDLC_STUB_FAILURE_PLAN='[{"step":"3.6","revision":0,"category":"CODE","unit":"unit-1"}]' \
#     docker compose -f infra/docker-compose.yml up -d worker
# rồi chạy lại script (gate.fixRound sẽ là 1).
# Cần: curl, python. Dùng: bash scripts/smoke-m5.sh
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
echo "project=$PROJECT job=$JOB"
echo "Temporal UI: http://localhost:8233/namespaces/default/workflows/$JOB  (workflow con: $JOB-unit-1-r1, $JOB-unit-2-r1, ...)"

# Chờ tới khi điều kiện python (trên JobView d, l = d['live']) đúng, tối đa 180 giây.
wait_for() {
  local cond=$1 view
  for _ in $(seq 1 180); do
    view=$(api "$BASE/api/orgs/$ORG/jobs/$JOB" "${AUTH[@]}")
    if echo "$view" | "$PY" -c "import sys,json; d=json.load(sys.stdin); l=d.get('live') or {}; sys.exit(0 if ($cond) else 1)"; then
      printf '%s' "$view"; return 0
    fi
    sleep 1
  done
  echo "timeout chờ: $cond; view cuối: $view" >&2; exit 1
}
show() {
  "$PY" -c "
import sys,json; d=json.load(sys.stdin); l=d.get('live') or {}
print('state', d['state'], '| phase', d['phase'])
for u in l.get('units', []):
    print('  unit', u['unitId'], u['stage'], 'lock v%s' % u['lockVersion'], 'dependsOn', u['dependsOn'])
g=l.get('gate') or {}
print('gate passed', g.get('lastPassed'), '| fix rounds', g.get('fixRound'), '| commit', (g.get('commitSha') or '')[:12], '|', g.get('lastReasons'))
ln=d.get('links') or {}
print('PR', ln.get('pullRequestUrl'), '| branch', ln.get('branch'), '| confluence pages', len(ln.get('confluencePages', {})))
if l.get('blockedReason'): print('BLOCKED:', l['blockedReason'])"
}
gate_sha() { "$PY" -c "import sys,json; print(((json.load(sys.stdin).get('live') or {}).get('gate') or {}).get('commitSha') or '')"; }

step "Requirement Gathering → duyệt tài liệu"
wait_for "d['state']=='AWAITING_DOCUMENT_APPROVAL'" >/dev/null
api -X POST "$BASE/api/orgs/$ORG/jobs/$JOB/approve" "${AUTH[@]}" -d '{"documentRevision":0,"comment":"ok"}' >/dev/null

step "Construction → Cổng G → PR, chờ review"
V=$(wait_for "d['state']=='AWAITING_PR_REVIEW'"); echo "$V" | show
SHA1=$(echo "$V" | gate_sha)

step "review: yêu cầu sửa code (route CODE) → 3.5a mọi unit → 3.6 → G → cập nhật PR"
api -X POST "$BASE/api/orgs/$ORG/jobs/$JOB/review" "${AUTH[@]}" \
  -d '{"decision":"CHANGES_REQUESTED","route":"CODE","comment":"Add pagination to the item list"}' >/dev/null
V=$(wait_for "d['state']=='AWAITING_PR_REVIEW' and (l.get('gate') or {}).get('commitSha') not in (None, '$SHA1')"); echo "$V" | show
SHA2=$(echo "$V" | gate_sha)

step "review: đổi thiết kế unit-1 (route DESIGN) → 3.1 + LOCK v2 → 3.5a/3.5b → cập nhật PR"
api -X POST "$BASE/api/orgs/$ORG/jobs/$JOB/review" "${AUTH[@]}" \
  -d '{"decision":"CHANGES_REQUESTED","route":"DESIGN","comment":"AC-2 must reject duplicate names","unitIds":["unit-1"]}' >/dev/null
wait_for "d['state']=='AWAITING_PR_REVIEW' and (l.get('gate') or {}).get('commitSha') not in (None, '$SHA2')" | show

step "review: duyệt → human-signoff + tag → COMPLETED"
api -X POST "$BASE/api/orgs/$ORG/jobs/$JOB/review" "${AUTH[@]}" -d '{"decision":"APPROVED","comment":"LGTM"}' >/dev/null
wait_for "d['state']=='COMPLETED'" | show

step "file Construction đã lưu (phiên bản mới nhất theo nhóm)"
api "$BASE/api/orgs/$ORG/jobs/$JOB/documents" "${AUTH[@]}" | "$PY" -c "
import sys,json
docs=json.load(sys.stdin)
latest={}
for x in docs: latest[x['path']]=max(latest.get(x['path'],0), x['version'])
for p in ['aidlc-docs/construction/unit-1/version-lock.json','aidlc-docs/construction/unit-2/version-lock.json',
          'backend/unit-1/src/index.ts','tests/bdd/features/unit-1.feature',
          'aidlc-docs/construction/build-and-test/bdd-qa-report.json','aidlc-docs/construction/build-and-test/human-signoff.md']:
    print('  v%s' % latest.get(p,'-'), p)
print('  tổng', len(latest), 'file,', len(docs), 'phiên bản')"

step "lịch sử job"
api "$BASE/api/orgs/$ORG/jobs/$JOB/history" "${AUTH[@]}" | "$PY" -c "
import sys,json; [print(' -',h['kind'],h['actor'],h['detail']) for h in json.load(sys.stdin)]"
echo; echo "OK"
