# 決済代行スタブ（別紙4）

## Sub-features
- `POST /payments`（order_id・amount・return_url → payment_id・pay_url）
- `GET /payments/{payment_id}`（status・amount・refunded_amount）
- `POST /refunds`（payment_id・amount・request_id → refund_id・status）。支払額超えは 422、同じ request_id は二重に返金しない
- 起こし方: `POST /_test/payments/{id}/complete` に `{"outcome":"succeeded|failed","delivery":"normal|duplicate|delayed","delay_seconds":N}`、`PUT /_test/payments/{id}/refund-behavior` に `{"mode":"no_response_applied|no_response_not_applied"}`（次の 1 回だけ）
- 通知の記録: `GET /_test/webhook-deliveries`、最後の本文と署名 `GET /_test/webhook-deliveries/last/raw`

## How to get to it (user POV)
- 住民は pay_url（`http://localhost:8090/pay/{id}`）を開き、「支払う（成功）」か「支払えない（失敗）」を押す。押すと return_url へ戻る。

## Driving it with curl / Playwright
- `scripts/verify-signature.sh` が支払 → 通知 → openssl での署名の突き合わせまでを行い、「一致しました」で終わる。
- `e2e/tests/smoke.spec.ts` の 2 本目が支払画面のボタンを押して succeeded になることを確かめる。

## Gotchas
- 通知の送り先はアプリの `/webhooks/payment`。PR #1 ではアプリに受け口が無く 403 になり、スタブは最大 8 回まで再送してやめる（PR #2 で受け口を作る）。
- 「返事が返らない」は応答を 30 秒（PAYMENT_REFUND_HANG）保留してから 504 を返す。呼び出し側の読み取りタイムアウトはこれより短くする。
- 状態はメモリ上だけ。スタブを再起動すると消える。
