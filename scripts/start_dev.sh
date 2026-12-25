#!/usr/bin/env bash
set -euo pipefail

export EEAAO_DATA_DIR="${EEAAO_DATA_DIR:-./data-dev}"
export EEAAO_MASTER_KEY="${EEAAO_MASTER_KEY:-0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef}"
export EEAAO_JWT_SECRET="${EEAAO_JWT_SECRET:-dev-jwt-secret-change-in-production-min32}"
export EEAAO_INTERNAL_TOKEN="${EEAAO_INTERNAL_TOKEN:-dev-internal-token-change-in-production}"
export EEAAO_ADMIN_PASSWORD="${EEAAO_ADMIN_PASSWORD:-change-me-dev}"
export EEAAO_AI_MODE="${EEAAO_AI_MODE:-confirm_high_risk}"

cargo build --workspace

for svc in eeaao-gateway eeaao-notify eeaao-planner eeaao-telemetry eeaao-accounts eeaao-ai; do
  "./target/debug/$svc" &
  echo "Started $svc (PID $!)"
done

sleep 1
echo "EEAAO Web Control UI: http://127.0.0.1:8080"
echo "Login: admin / $EEAAO_ADMIN_PASSWORD"
