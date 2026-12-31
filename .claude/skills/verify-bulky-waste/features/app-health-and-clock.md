# アプリの起動・健康確認・現在日時の指定

## Sub-features
- 健康確認（DB を含む）: `GET /actuator/health`
- 現在日時: `GET /api/clock` → `{"now":"...+09:00","zone":"Asia/Tokyo"}`
- PR #1 では上の 2 つ以外は拒否（4xx）

## How to get to it (user POV)
- ブラウザか curl で `http://localhost:8080/actuator/health` と `http://localhost:8080/api/clock` を開く。

## Driving it with curl / Playwright
- `curl -sf http://localhost:8080/actuator/health` が `"status":"UP"` を含む。
- `APP_CLOCK_START_AT=2027-04-28T16:59:00+09:00 APP_CLOCK_FROZEN=true docker compose up -d --wait app` のあと `curl -s http://localhost:8080/api/clock` が `"now":"2027-04-28T16:59+09:00"`。
- `APP_CLOCK_FROZEN` を外すと、指定日時から実時間で進む（10 秒後に再度問い合わせると 10 秒進んでいる）。

## Gotchas
- 日時指定を外すときは、環境変数を付けずに `docker compose up -d --wait app` をやり直す（.env の値が使われる）。
- JRE イメージに curl が無いため、コンテナ内のヘルスチェックは `/opt/app/healthcheck.sh <port>`（bash の /dev/tcp）。
