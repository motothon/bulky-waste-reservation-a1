---
name: verify-bulky-waste
description: 粗大ごみ収集予約（Spring Boot アプリ・決済スタブ・Mailpit・PostgreSQL を docker compose で起動）を、HTTP とブラウザの入口から実際に動かして確かめる。機能追加・設定変更のあと、テストだけでなく起動した一式で動作を証明したいときに使う。
---

# verify-bulky-waste

実体は `scripts/verify-local.sh`（実行権限あり）。リポジトリ直下で動かす。

## Launch
- `scripts/verify-local.sh up` — `.env` が無ければ乱数で作り、`docker compose up -d --build --wait` で 4 サービス（db / mail / payment-stub / app）が healthy になるまで待つ。空の DB から Flyway が V1〜V4 を流し、初期アカウント 5 件にパスワードを入れる。
- 日時を指定するなら、起動前に `APP_CLOCK_START_AT=2027-04-28T16:59:00+09:00 APP_CLOCK_FROZEN=true` を付けて `docker compose up -d --wait app`。
- 前提: Docker、bash、curl、openssl、Node 24（drive の Playwright）。ポート 8080・8090・8025・1025・15432 を使う。同じポートを使う別の一式があると二重に起動できない（並べて動かさない）。

## Doctor
- `scripts/verify-local.sh doctor` — 読むだけ。4 サービスが healthy、マイグレーションのログ、`/actuator/health` が UP、`/api/clock` の現在日時を出す。何かおかしいときは最初にこれ。

## Drive
- `scripts/verify-local.sh drive` — 次を実際に動かす。
  - 決済スタブ: `POST /payments` → `POST /_test/payments/{id}/complete` で通知を送らせ、`GET /_test/webhook-deliveries/last/raw` の本文から openssl で HMAC-SHA256 を計算し直して `X-Signature` と突き合わせる（`scripts/verify-signature.sh`）。
  - Playwright（`e2e/tests/smoke.spec.ts`、スマートフォン幅 Pixel 7）: アプリの健康確認と日本時間の現在日時、支払画面 `/pay/{id}` の「支払う（成功）」ボタン → return_url へ戻り `GET /payments/{id}` が succeeded、Mailpit の API。
- 機能ごとの動かし方は `features/README.md`。

## Evidence
- `verify-evidence/<日時>/` に signature.txt・e2e.txt・playwright-report・clock.json・compose.log を残す（コミットしない）。
- 証明の基準: 利用者の入口（HTTP・画面）を通す。試験用の口（`/_test/...`）は決済会社の外側の動きを起こすためだけに使い、アプリ側の状態は公開の API や DB で確かめる。メール送信は Mailpit の `GET /api/v1/messages` で届いた中身を見る。

## Cleanup
- `scripts/verify-local.sh down` — 自分で起動した compose 一式を止め、DB ボリュームを消す。`verify-evidence/` は消さない。
