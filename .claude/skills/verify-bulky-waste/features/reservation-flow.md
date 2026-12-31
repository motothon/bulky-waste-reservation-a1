# 住民・職員・業者の画面の通し（PR #2）

## Sub-features
- 住民: `/apply` で申込 → `/r/{token}`（43 文字）→ 支払（決済スタブ）→ 通知で確定 → 品目を減らす（差額を返金）・収集日を変える・取消（残りを返金）
- 職員: `/login`（初回はパスワード変更）→ `/staff/reservations` の検索・詳細・返金・代理入力 `/staff/apply`・日次集計の CSV `/staff/settlements/{日付}.csv`
- 業者: `/vendor/collections`（自分の地区・7 日先まで・メールと手数料は出さない）

## How to get to it (user POV)
- アプリの時計を受付期間中にして起動する: `APP_CLOCK_START_AT=2027-04-26T10:00:00+09:00 docker compose up -d --build --wait`

## Driving it with curl / Playwright
- `e2e/tests/flow.spec.ts`。`INITIAL_ACCOUNT_PASSWORD` を環境に入れて動かす（`scripts/verify-local.sh drive` は `.env` を読む）。
- メールは Mailpit の `GET /api/v1/search?query=to:"..."` で宛先ごとに見る。

## Gotchas
- 実日時（2027-04-01 09:00 より前）のままだと申し込める収集日が無い。
- 職員・業者は初回ログインでパスワードを「初期パスワード-e2e」へ変える。2 回目以降の試験はそちらでログインする（DB を消せば戻る）。
- 確定は通知の後に裏で反映するので、画面は開き直して待つ（試験は最大 20 秒）。
