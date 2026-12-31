#!/usr/bin/env bash
# 決済スタブが付けた X-Signature を、アプリやスタブのコードを使わずに openssl で計算し直して突き合わせる。
# 前提: docker compose で決済スタブ（localhost:8090）が動いていて、.env に PAYMENT_WEBHOOK_SECRET がある。
set -euo pipefail
cd "$(dirname "$0")/.."
STUB="${STUB_URL:-http://localhost:8090}"
SECRET="$(grep '^PAYMENT_WEBHOOK_SECRET=' .env | cut -d= -f2-)"
work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT

# 1) 支払を始め、試験用の口で成功させて通知を 1 通送らせる
pid="$(curl -sf -X POST "$STUB/payments" -H 'Content-Type: application/json' \
  -d '{"order_id":"SIG-CHECK","amount":2400,"return_url":"http://localhost:8080/"}' | sed -E 's/.*"payment_id":"([^"]+)".*/\1/')"
curl -sf -X POST "$STUB/_test/payments/$pid/complete" -H 'Content-Type: application/json' -d '{"outcome":"succeeded"}' >/dev/null
sleep 2

# 2) 送った本文（バイト列そのまま）と、付けた署名を取り出す
curl -sf -D "$work/headers" -o "$work/body.json" "$STUB/_test/webhook-deliveries/last/raw"
sent="$(grep -i '^x-signature:' "$work/headers" | cut -d: -f2 | tr -d ' \r\n')"

# 3) 本文と鍵から openssl で HMAC-SHA256 を計算し直す
recomputed="$(openssl dgst -sha256 -hmac "$SECRET" -r "$work/body.json" | cut -d' ' -f1)"

echo "本文:         $(cat "$work/body.json")"
echo "X-Signature:  $sent"
echo "openssl 計算: $recomputed"
if [ "$sent" = "$recomputed" ]; then
  echo "一致しました"
else
  echo "一致しません" >&2
  exit 1
fi
