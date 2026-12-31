package jp.kakuu.paymentstub;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * @param webhookUrl          通知を送る先（市の仕組みの受け口）
 * @param webhookSecret       通知本文の HMAC-SHA256 の鍵（環境変数 PAYMENT_WEBHOOK_SECRET から渡す）
 * @param publicBaseUrl       pay_url に使う、ブラウザから見えるスタブの URL
 * @param webhookMaxAttempts  2xx 以外のときの再送を含めた最大送信回数
 * @param webhookRetryDelay   最初の再送までの待ち（以後 2 倍ずつ延ばす）
 * @param duplicateGap        「2 回届く」で 2 通目を送るまでの間隔
 * @param refundHang          「返事が返らない」で応答を保留する時間（呼び出し側の読み取りタイムアウトより長くする）
 */
@Validated
@ConfigurationProperties("stub")
public record StubProperties(
        @jakarta.validation.constraints.NotBlank String webhookUrl,
        @jakarta.validation.constraints.Size(min = 16) String webhookSecret,
        @jakarta.validation.constraints.NotBlank String publicBaseUrl,
        @jakarta.validation.constraints.Positive int webhookMaxAttempts,
        Duration webhookRetryDelay,
        Duration duplicateGap,
        Duration refundHang) {
}
