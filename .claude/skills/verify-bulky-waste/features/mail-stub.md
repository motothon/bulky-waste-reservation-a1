# メールのテストスタブ（Mailpit）

## Sub-features
- SMTP `localhost:1025` で受け、`http://localhost:8025` の画面と API で中身を見る
- 送信失敗を起こす: `PUT http://localhost:8025/api/v1/chaos` に `{"Recipient":{"ErrorCode":451,"Probability":100}}`（戻すときは Probability を 0）

## How to get to it (user POV)
- 職員・試験担当がブラウザで `http://localhost:8025` を開き、届いたメールを見る。

## Driving it with curl / Playwright
- `curl -s http://localhost:8025/api/v1/messages` の `messages_count` と `Subject`。
- 失敗の観測は `app/src/test/java/jp/kakuu/bulkywaste/infrastructure/SmtpMailGatewayTest.java` が自動で確かめる（451 で Failed が返り、メールは届かない）。

## Gotchas
- chaos の設定は Mailpit を再起動すると消える。試験の後は Probability を 0 に戻す。
