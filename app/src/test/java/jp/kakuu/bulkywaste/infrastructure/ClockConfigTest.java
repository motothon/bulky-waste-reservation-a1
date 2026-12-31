package jp.kakuu.bulkywaste.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import jp.kakuu.bulkywaste.infrastructure.time.ClockConfig;
import jp.kakuu.bulkywaste.infrastructure.time.ClockProperties;
import org.junit.jupiter.api.Test;

class ClockConfigTest {

    private static final OffsetDateTime START = OffsetDateTime.parse("2027-04-28T16:59:00+09:00");

    @Test
    void 固定を指定するとその日時で止まる() throws InterruptedException {
        Clock clock = new ClockConfig().clock(new ClockProperties(START, true));
        Instant first = clock.instant();
        Thread.sleep(20);
        assertThat(first).isEqualTo(START.toInstant());
        assertThat(clock.instant()).isEqualTo(START.toInstant());
        assertThat(clock.getZone().getId()).isEqualTo("Asia/Tokyo");
    }

    @Test
    void 開始日時だけ指定するとそこから実時間で進む() throws InterruptedException {
        Clock clock = new ClockConfig().clock(new ClockProperties(START, false));
        Instant first = clock.instant();
        Thread.sleep(50);
        Instant second = clock.instant();
        assertThat(Duration.between(START.toInstant(), first)).isBetween(Duration.ZERO, Duration.ofSeconds(5));
        assertThat(second).isAfter(first);
    }

    @Test
    void 指定しなければ実際の日時に近い() {
        Clock clock = new ClockConfig().clock(new ClockProperties(null, false));
        assertThat(clock.instant()).isAfter(Instant.parse("2026-01-01T00:00:00Z"));
        assertThat(clock.getZone().getId()).isEqualTo("Asia/Tokyo");
    }
}
