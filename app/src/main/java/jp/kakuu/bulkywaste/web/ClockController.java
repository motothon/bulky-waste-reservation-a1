package jp.kakuu.bulkywaste.web;

import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.Map;
import jp.kakuu.bulkywaste.domain.calendar.BusinessTime;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** アプリが「今」をいつと見ているかを返す（日時を指定した起動の確認用）。 */
@RestController
public class ClockController {

    private final Clock clock;

    public ClockController(Clock clock) {
        this.clock = clock;
    }

    @GetMapping("/api/clock")
    public Map<String, String> now() {
        return Map.of(
                "now", OffsetDateTime.now(clock).atZoneSameInstant(BusinessTime.ZONE).toOffsetDateTime().toString(),
                "zone", BusinessTime.ZONE.getId());
    }
}
