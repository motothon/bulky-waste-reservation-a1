package jp.kakuu.bulkywaste.infrastructure.time;

import java.time.Clock;
import java.time.Duration;
import jp.kakuu.bulkywaste.domain.calendar.BusinessTime;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * アプリ内の「今の日時」を取り出す唯一の場所。ほかのコードは注入された {@link Clock} だけを使う
 * （ArchUnit の試験 NoDirectNowArchTest で、ここ以外からの現在日時の直接取得を禁じている）。
 */
@Configuration(proxyBeanMethods = false)
public class ClockConfig {

    private static final Logger LOG = LoggerFactory.getLogger(ClockConfig.class);

    @Bean
    public Clock clock(ClockProperties properties) {
        Clock system = Clock.system(BusinessTime.ZONE);
        if (properties.startAt() == null) {
            return system;
        }
        if (properties.frozen()) {
            LOG.warn("現在日時を {} に固定して起動します（試験用）", properties.startAt());
            return Clock.fixed(properties.startAt().toInstant(), BusinessTime.ZONE);
        }
        LOG.warn("現在日時を {} から進めて起動します（試験用）", properties.startAt());
        return Clock.offset(system, Duration.between(system.instant(), properties.startAt().toInstant()));
    }
}
