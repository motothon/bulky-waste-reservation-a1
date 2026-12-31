# 粗大ごみ収集予約（架空市）

粗大ごみの収集予約と手数料のカード払いを受け付ける仕組み。1 台のパソコンで、アプリ本体・PostgreSQL・決済代行のテストスタブ・メールのテストスタブを docker compose で起動する。
PR #1 は土台（DB の形と制約・初期データ・スタブ・日時の差し替え・CI）だけで、画面と業務の処理は PR #2 で載せる。

## 必要なもの

| もの | 版 | 確認 |
|---|---|---|
| JDK | Eclipse Temurin 25 | `"$JAVA_HOME/bin/java" -version` が 25 を出す（Maven Wrapper は `JAVA_HOME` の JDK を使う） |
| Docker | Docker Desktop / Engine（Compose v2） | `docker compose version` |
| bash・curl・openssl | Windows は Git Bash に同梱 | `openssl version` |
| Node.js | 24（通しの試験だけで使う） | `node -v` |

グローバルの mvn は要らない（リポジトリの `mvnw` を使う）。

## 起動と確認の手順（上から順に）

```bash
# 0) 取得
git clone https://github.com/motothon/bulky-waste-reservation-a1.git
cd bulky-waste-reservation-a1

# 1) ビルドと試験（Checkstyle・単体試験・実 DB の試験（Testcontainers）・スタブの契約試験・ArchUnit・JaCoCo）
./mvnw -B verify

# 2) 秘密の値を乱数で作る（.env に書く。.env はコミットしない。見本は config/env.sample）
./scripts/init-env.sh

# 3) 全サービスを起動し、全部のヘルスチェックが正常になるまで待つ
docker compose up -d --build --wait
docker compose ps

# 4) マイグレーションの完了を確かめる（初回は "Successfully applied 4 migrations"、2 回目以降は "is up to date"）
docker compose logs app | grep -E 'Successfully applied|is up to date'

# 5) アプリのヘルスチェック（"status":"UP"）と、アプリが見ている現在日時
curl -s http://localhost:8080/actuator/health
curl -s http://localhost:8080/api/clock

# 6) 決済スタブの署名を、アプリやスタブのコードを使わず openssl で計算し直して突き合わせる（「一致しました」で終わる）
./scripts/verify-signature.sh

# 7) 通しの試験（Playwright、スマートフォン幅）
(cd e2e && npm ci && npx playwright install chromium && npx playwright test)

# 8) 止める（DB のデータも消すなら -v）
docker compose down -v
```

Windows では Git Bash で実行する。`JAVA_HOME` が JDK 25 を指していないときは、先に `export JAVA_HOME="/c/Program Files/Eclipse Adoptium/jdk-25..."`（実際の導入先）を実行する。

## 使うポート

| ポート | サービス |
|---|---|
| 8080 | アプリ本体 |
| 8090 | 決済代行のテストスタブ（API と支払画面） |
| 8025 | メールのテストスタブ Mailpit（画面と API） |
| 1025 | Mailpit の SMTP |
| 15432 | PostgreSQL（コンテナ内は 5432） |

5173・8787 は使わない（CI でも `docker compose ps` の結果に含まれないことを確かめている）。

## 今の日時を指定して動かす

アプリ内の「今」は `java.time.Clock` の 1 か所（`app/.../infrastructure/time/ClockConfig.java`）からだけ取る。ほかの場所で `Instant.now()` などを直接呼ぶと ArchUnit の試験が失敗する。

```bash
# 2027-04-28 16:59:00（日本時間）で止める
APP_CLOCK_START_AT=2027-04-28T16:59:00+09:00 APP_CLOCK_FROZEN=true docker compose up -d --wait app
curl -s http://localhost:8080/api/clock   # → {"now":"2027-04-28T16:59+09:00","zone":"Asia/Tokyo"}

# 2027-09-30 23:59:50 から実時間で進める（10 秒後に 10 月 1 日になる）
APP_CLOCK_START_AT=2027-09-30T23:59:50+09:00 docker compose up -d --wait app

# 指定をやめる
docker compose up -d --wait app
```

`.env` の `APP_CLOCK_START_AT` / `APP_CLOCK_FROZEN` に書いてもよい。試験では `@IntegrationTest` が 2027-04-28 16:59 で止めた時計を使う。

## 日付と時刻の決まり

- DB の日時はすべて `timestamptz`（時点）。日付の境界（締め切り・日次集計の 1 日）は日本時間（Asia/Tokyo）で切る。
- JVM・DB セッションの既定タイムゾーンには頼らない。SQL で日付にするときは `(列 AT TIME ZONE 'Asia/Tokyo')::date` と書く（`列::date` はセッションのタイムゾーンで結果が変わる）。試験は America/New_York で動かして、既定に頼るコードを炙り出す。
- 締め切りは「その日の 17:00:00 になったら受け付けない」。集計の 1 日は日本時間の 0:00 以上、翌日 0:00 未満。

## 決済代行のテストスタブ（別紙4）

| すること | 入口 |
|---|---|
| 支払を始める | `POST /payments` `{"order_id","amount","return_url"}` → `{"payment_id","pay_url"}` |
| 支払を調べる | `GET /payments/{payment_id}` → `{"status","amount","refunded_amount"}` |
| 返金する | `POST /refunds` `{"payment_id","amount","request_id"}` → `{"refund_id","status"}`。支払額を超えると 422、同じ request_id は二重に返金しない |
| 試験で支払を完了させる | `POST /_test/payments/{id}/complete` `{"outcome":"succeeded"\|"failed","delivery":"normal"\|"duplicate"\|"delayed","delay_seconds":N}` |
| 次の返金で返事を返さない | `PUT /_test/payments/{id}/refund-behavior` `{"mode":"no_response_applied"\|"no_response_not_applied"}` |
| 送った通知の記録 | `GET /_test/webhook-deliveries`、最後の本文と署名は `GET /_test/webhook-deliveries/last/raw` |

通知は本文（UTF-8 のバイト列）の HMAC-SHA256 を小文字 16 進数で `X-Signature` に付けて `PAYMENT_WEBHOOK_URL` へ送り、2xx 以外なら 1 秒・2 秒・4 秒…と延ばして最大 8 回まで再送する。

### 署名を自分で確かめる手順

`./scripts/verify-signature.sh` は次を行う。手で行うときも同じ。

```bash
SECRET=$(grep '^PAYMENT_WEBHOOK_SECRET=' .env | cut -d= -f2-)
PID=$(curl -s -X POST localhost:8090/payments -H 'Content-Type: application/json' \
  -d '{"order_id":"SIG-CHECK","amount":2400,"return_url":"http://localhost:8080/"}' | sed -E 's/.*"payment_id":"([^"]+)".*/\1/')
curl -s -X POST localhost:8090/_test/payments/$PID/complete -H 'Content-Type: application/json' -d '{"outcome":"succeeded"}'
sleep 2
curl -s -D headers.txt -o body.json localhost:8090/_test/webhook-deliveries/last/raw
grep -i '^x-signature:' headers.txt                     # スタブが付けた値
openssl dgst -sha256 -hmac "$SECRET" -r body.json        # 本文と鍵から計算し直した値（先頭の 64 桁が一致する）
```

## メールのテストスタブ（Mailpit）

- 届いたメールは http://localhost:8025 の画面か `GET http://localhost:8025/api/v1/messages` で見る。
- 送信失敗を起こす: `curl -X PUT localhost:8025/api/v1/chaos -H 'Content-Type: application/json' -d '{"Recipient":{"ErrorCode":451,"Probability":100}}'`（戻すときは `Probability` を 0）。

## 秘密の値

Webhook の署名鍵・DB のパスワード・初期アカウントのパスワードはリポジトリに置かない。`scripts/init-env.sh` が乱数で `.env`（`.gitignore` 済み）に作り、compose が環境変数として渡す。
初期アカウント（職員 `staff01`〜`staff03`、業者 `vendor-east`・`vendor-west`）は DB にパスワード無しで入り、アプリの起動時に `INITIAL_ACCOUNT_PASSWORD` のハッシュが入る（初回ログインで変更を求める印つき。ログイン画面は PR #2）。

## そのほかのコマンド

```bash
./mvnw -B -pl app -Dcheckstyle.skip test-compile org.pitest:pitest-maven:mutationCoverage   # ミューテーション試験（app/target/pit-reports）
scripts/verify-local.sh up|doctor|drive|down                                                    # 起動した一式での確認（.claude/skills/verify-bulky-waste）
```

`experiments/pr1/` は PR #1 の設計判断に使った使い捨ての実験（ビルドには含まない）。
