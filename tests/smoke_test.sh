#!/usr/bin/env bash
set -euo pipefail

BASE_URL="${EEAAO_BASE_URL:-http://127.0.0.1:8080}"
ADMIN_USER="${EEAAO_ADMIN_USER:-admin}"
ADMIN_PASS="${EEAAO_ADMIN_PASSWORD:-dev-admin-password}"

echo "==> 1. Gateway healthz"
curl -sf "$BASE_URL/healthz" | jq -e '.status == "ok"' > /dev/null

echo "==> 2. Admin login (JWT)"
TOKEN="$(curl -sf -X POST "$BASE_URL/api/v1/auth/login" \
  -H 'Content-Type: application/json' \
  -d "{\"username\":\"$ADMIN_USER\",\"password\":\"$ADMIN_PASS\"}" | jq -r '.access_token')"
test -n "$TOKEN" && test "$TOKEN" != "null"
AUTH=(-H "Authorization: Bearer $TOKEN" -H 'Content-Type: application/json')

echo "==> 3. System services status"
curl -sf "$BASE_URL/api/v1/system/services" "${AUTH[@]}" | jq '.services | {planner,notify,telemetry,accounts,ai}'

echo "==> 4. Planner: note + FTS5 search + task + holiday"
curl -sf -X POST "$BASE_URL/api/v1/planner/notes" "${AUTH[@]}" \
  -d '{"title":"Smoke Test","body":"Pergi ke Bandung akhir pekan","tags":"smoke"}' > /dev/null
FTS_COUNT="$(curl -sf "$BASE_URL/api/v1/planner/notes/search?q=Bandung" "${AUTH[@]}" | jq 'length')"
test "$FTS_COUNT" -ge 1

curl -sf -X POST "$BASE_URL/api/v1/planner/holidays" "${AUTH[@]}" \
  -d '{"date":"2026-08-17","name":"Hari Kemerdekaan RI","country":"ID","is_national":true}' > /dev/null
curl -sf "$BASE_URL/api/v1/planner/holidays?year=2026&country=ID" "${AUTH[@]}" | jq -e 'length >= 1' > /dev/null

echo "==> 5. Telemetry batch & summary"
NOW_ISO="$(date -u +%Y-%m-%dT%H:%M:%SZ)"
curl -sf -X POST "$BASE_URL/api/v1/telemetry/batch" "${AUTH[@]}" \
  -d "{\"device_id\":\"smoke-phone\",\"samples\":[{\"metric_type\":\"app_usage\",\"app_package\":\"com.example.smoke\",\"duration_secs\":90,\"battery_pct\":85,\"recorded_at\":\"$NOW_ISO\"}]}" > /dev/null
curl -sf "$BASE_URL/api/v1/telemetry/summary?device_id=smoke-phone&range=7d" "${AUTH[@]}" \
  | jq -e '.total_duration_secs >= 90' > /dev/null

echo "==> 6. Find My Phone location ping & latest"
curl -sf -X POST "$BASE_URL/api/v1/fmp/smoke-phone/location" "${AUTH[@]}" \
  -d '{"latitude":-6.2088,"longitude":106.8456,"accuracy_m":10,"battery_pct":85}' > /dev/null
curl -sf "$BASE_URL/api/v1/fmp/smoke-phone/latest" "${AUTH[@]}" \
  | jq -e '.device_id == "smoke-phone"' > /dev/null

echo "==> 7. Accounts: OAuth secret redaction check"
OAUTH_RESP="$(curl -sf -X POST "$BASE_URL/api/v1/accounts/oauth" "${AUTH[@]}" \
  -d '{"provider":"spotify","account_label":"smoke","scopes":["user-read-playback-state"],"secret_payload":"DO_NOT_LEAK_TOKEN"}')"
echo "$OAUTH_RESP" | grep -vq "DO_NOT_LEAK_TOKEN"
curl -sf "$BASE_URL/api/v1/accounts/oauth" "${AUTH[@]}" | grep -vq "DO_NOT_LEAK_TOKEN"
curl -sf "$BASE_URL/api/v1/accounts/health" "${AUTH[@]}" | jq -e '.oauth_total >= 1' > /dev/null

echo "==> 8. AI Control Plane: read allowed, high_risk queued for approval"
curl -sf "$BASE_URL/api/v1/ai/tools" "${AUTH[@]}" | jq -e '.tools | length > 10' > /dev/null
APPROVAL_ID="$(curl -sf -X POST "$BASE_URL/api/v1/ai/tools/fmp.send_command/invoke" "${AUTH[@]}" \
  -d '{"arguments":{"device_id":"smoke-phone","command":"ring"}}' | jq -r '.approval_id')"
test -n "$APPROVAL_ID" && test "$APPROVAL_ID" != "null"
echo "    Pending approval created: $APPROVAL_ID"

echo "==> 9. AI Report generation"
curl -sf -X POST "$BASE_URL/api/v1/ai/reports/generate" "${AUTH[@]}" \
  -d '{"report_type":"daily_digest","use_ai_summary":false,"notify":false}' \
  | jq -e '.report_type == "daily_digest"' > /dev/null

echo "==> 10. MCP JSON-RPC tools/list via scoped token"
MCP_TOKEN="$(curl -sf -X POST "$BASE_URL/api/v1/auth/tokens" "${AUTH[@]}" \
  -d '{"name":"smoke-mcp","scopes":["mcp:access"]}' | jq -r '.token')"
curl -sf -X POST "$BASE_URL/api/v1/mcp" \
  -H "Authorization: Bearer $MCP_TOKEN" -H 'Content-Type: application/json' \
  -d '{"jsonrpc":"2.0","id":1,"method":"tools/list"}' \
  | jq -e '.result.tools | length > 10' > /dev/null

echo "==> ALL SMOKE TESTS PASSED"
