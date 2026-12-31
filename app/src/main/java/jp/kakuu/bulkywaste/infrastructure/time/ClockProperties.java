package jp.kakuu.bulkywaste.infrastructure.time;

import java.time.OffsetDateTime;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 「今の日時」の差し替え設定。
 *
 * @param startAt 起動時点の日時として扱う日時（例: 2027-04-28T16:59:00+09:00）。未指定なら実際の日時。
 * @param frozen  true なら startAt で止める。false なら startAt から実時間で進める。
 */
@ConfigurationProperties("app.clock")
public record ClockProperties(OffsetDateTime startAt, boolean frozen) {
}
