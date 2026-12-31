package jp.kakuu.bulkywaste.web;

import java.time.Clock;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.Map;
import jp.kakuu.bulkywaste.application.query.ReservationQueries;
import jp.kakuu.bulkywaste.application.reservation.ReferenceData;
import jp.kakuu.bulkywaste.application.reservation.Reservation;
import jp.kakuu.bulkywaste.application.reservation.ReservationService;
import jp.kakuu.bulkywaste.domain.calendar.BusinessTime;
import jp.kakuu.bulkywaste.domain.reservation.ReservationStatus;
import org.springframework.stereotype.Component;
import org.springframework.ui.Model;

/** 住民の確認画面（3.2）と職員の詳細（3.4）に共通の中身。できる操作と締め切りは同じ決まりから出す。 */
@Component
public class ReservationPage {

    /** 明細の 1 行。 */
    public record ItemLine(int itemId, String name, int quantity, int unitFeeYen) {
    }

    private final ReservationQueries queries;
    private final ReservationService service;
    private final ReferenceData ref;
    private final Clock clock;

    public ReservationPage(ReservationQueries queries, ReservationService service, ReferenceData ref, Clock clock) {
        this.queries = queries;
        this.service = service;
        this.ref = ref;
        this.clock = clock;
    }

    public void fill(Model model, long id) {
        ReservationQueries.Detail detail = queries.detail(id);
        Reservation r = detail.reservation();
        Instant now = clock.instant();
        Instant changeDeadline = ref.deadlines().changeDeadline(r.collectionDate());
        boolean canChange = r.status().isChangeable() && now.isBefore(changeDeadline);
        boolean canPay = r.status() == ReservationStatus.PENDING_PAYMENT && now.isBefore(r.holdExpiresAt());
        List<ItemLine> lines = r.items().entrySet().stream().map((Map.Entry<Integer, Integer> e) -> {
            var item = ref.catalog().find(e.getKey()).orElseThrow();
            return new ItemLine(item.id(), item.name(), e.getValue(), item.feeYen());
        }).toList();
        model.addAttribute("d", detail);
        model.addAttribute("r", r);
        model.addAttribute("lines", lines);
        model.addAttribute("statusLabel", Messages.status(r.status()));
        model.addAttribute("resultLabel", Messages.result(r.collectionResult()));
        model.addAttribute("changeDeadline", local(changeDeadline));
        model.addAttribute("holdExpiresAt", r.holdExpiresAt() == null ? null : local(r.holdExpiresAt()));
        model.addAttribute("canChange", canChange);
        model.addAttribute("canPay", canPay);
        model.addAttribute("paymentPending", detail.payments().stream().anyMatch(p -> p.current() && "PENDING".equals(p.status())));
        model.addAttribute("changeDates", canChange ? service.availableDates(r.townId()).stream()
                .filter(a -> !a.date().equals(r.collectionDate())).toList() : List.of());
    }

    public static ZonedDateTime local(Instant instant) {
        return instant.atZone(BusinessTime.ZONE);
    }
}
