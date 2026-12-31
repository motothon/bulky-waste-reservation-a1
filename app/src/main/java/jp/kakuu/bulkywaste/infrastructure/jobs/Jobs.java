package jp.kakuu.bulkywaste.infrastructure.jobs;

import jp.kakuu.bulkywaste.application.refund.RefundService;
import jp.kakuu.bulkywaste.application.reservation.ReservationService;
import jp.kakuu.bulkywaste.application.settlement.SettlementService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

/**
 * 自動で動く処理。どれも「今」を注入された Clock で判断し、何度動いても同じ結果に収まる。
 * 時刻の決まった cron にしないのは、日時を差し替えて起動したときも 1 時の集計が動くようにするため。
 */
@Configuration(proxyBeanMethods = false)
@EnableScheduling
@ConditionalOnProperty(name = "app.jobs.enabled", havingValue = "true", matchIfMissing = true)
public class Jobs {

    private static final Logger LOG = LoggerFactory.getLogger(Jobs.class);

    private final ReservationService reservations;
    private final RefundService refunds;
    private final SettlementService settlements;

    public Jobs(ReservationService reservations, RefundService refunds, SettlementService settlements) {
        this.reservations = reservations;
        this.refunds = refunds;
        this.settlements = settlements;
    }

    @Scheduled(fixedDelayString = "${app.jobs.hold-expiry-interval:15s}", initialDelayString = "5s")
    public void expireHolds() {
        int n = reservations.expireDueHolds();
        if (n > 0) {
            LOG.info("支払の期限を過ぎた申込 {} 件の枠を空けました", n);
        }
    }

    @Scheduled(fixedDelayString = "${app.jobs.refund-retry-interval:30s}", initialDelayString = "10s")
    public void retryRefunds() {
        refunds.retryPending();
    }

    @Scheduled(fixedDelayString = "${app.jobs.settlement-interval:60s}", initialDelayString = "15s")
    public void settle() {
        var made = settlements.runDue();
        if (!made.isEmpty()) {
            LOG.info("日次集計を作りました: {}", made);
        }
    }
}
