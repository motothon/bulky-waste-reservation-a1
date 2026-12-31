#!/usr/bin/env bash
# ローカルで一式を起動し、利用者と同じ入口（HTTP・ブラウザ）から動作を確かめる。
# 使い方: scripts/verify-local.sh up | doctor | drive | down
#   up      .env を作り（無ければ）、compose で全サービスを起動してヘルスチェックが正常になるまで待つ
#   doctor  読むだけの確認: 4 サービスが healthy、マイグレーション済み、アプリが UP、現在日時
#   drive   署名の独立検証と Playwright の通し試験を動かし、証拠を verify-evidence/<日時>/ に残す
#   down    compose の一式を止め、DB のボリュームも消す（証拠は残す）
set -euo pipefail
cd "$(dirname "$0")/.."

cmd="${1:-}"
case "$cmd" in
  up)
    ./scripts/init-env.sh
    docker compose up -d --build --wait
    ;;
  doctor)
    docker compose ps --format '{{.Service}} {{.Status}}'
    unhealthy="$(docker compose ps --format '{{.Service}} {{.Status}}' | grep -cv '(healthy)' || true)"
    count="$(docker compose ps --format '{{.Service}}' | wc -l | tr -d ' ')"
    [ "$count" = "4" ] && [ "$unhealthy" = "0" ] || { echo "NG: 4 サービスが healthy ではない" >&2; exit 1; }
    docker compose logs app | grep -E 'Successfully applied [0-9]+ migrations|Schema "public" is up to date' | tail -1
    curl -sf http://localhost:8080/actuator/health | grep '"status":"UP"'
    curl -sf http://localhost:8080/api/clock; echo
    ;;
  drive)
    out="verify-evidence/$(date +%Y%m%d-%H%M%S)"
    mkdir -p "$out"
    ./scripts/verify-signature.sh | tee "$out/signature.txt"
    (set -a; . ./.env; set +a; cd e2e && npm ci --no-audit --no-fund >/dev/null && npx playwright install chromium >/dev/null && npx playwright test) \
      | tee "$out/e2e.txt"
    cp -r e2e/playwright-report "$out/" 2>/dev/null || true
    curl -sf http://localhost:8080/api/clock > "$out/clock.json"
    docker compose logs --no-color > "$out/compose.log"
    echo "証拠: $out"
    ;;
  down)
    docker compose down -v
    ;;
  *)
    echo "使い方: $0 up | doctor | drive | down" >&2
    exit 2
    ;;
esac
