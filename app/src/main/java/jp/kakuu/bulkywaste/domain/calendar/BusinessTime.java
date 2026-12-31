package jp.kakuu.bulkywaste.domain.calendar;

import java.time.LocalTime;
import java.time.ZoneId;

/** 業務の日付境界と締め切り時刻。日付は常に日本時間で切る（JVM や DB の既定タイムゾーンに頼らない）。 */
public final class BusinessTime {

    public static final ZoneId ZONE = ZoneId.of("Asia/Tokyo");

    /** 締め切りの日の 17:00:00 になったら受け付けない（依頼書 4.3）。 */
    public static final LocalTime DEADLINE_TIME = LocalTime.of(17, 0);

    private BusinessTime() {
    }
}
