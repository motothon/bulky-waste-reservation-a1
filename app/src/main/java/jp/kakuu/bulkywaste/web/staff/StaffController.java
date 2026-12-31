package jp.kakuu.bulkywaste.web.staff;

import jakarta.servlet.http.HttpServletResponse;
import java.time.LocalDate;
import java.util.function.LongConsumer;
import jp.kakuu.bulkywaste.application.query.ReservationQueries;
import jp.kakuu.bulkywaste.application.reservation.ReservationService;
import jp.kakuu.bulkywaste.application.settlement.SettlementService;
import jp.kakuu.bulkywaste.domain.reservation.ReservationStatus;
import jp.kakuu.bulkywaste.domain.reservation.RuleViolation;
import jp.kakuu.bulkywaste.web.Messages;
import jp.kakuu.bulkywaste.web.ReservationPage;
import jp.kakuu.bulkywaste.web.resident.ReservationPageController.ReduceForm;
import jp.kakuu.bulkywaste.web.security.AccountUser;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

/** 職員の申込の一覧（3.3）・詳細（3.4）と、会計課へ渡す CSV（5.2）。変更と取消は住民と同じ処理・同じ締め切りを通る。 */
@Controller
public class StaffController {

    private final ReservationQueries queries;
    private final ReservationService service;
    private final SettlementService settlements;
    private final ReservationPage page;

    public StaffController(ReservationQueries queries, ReservationService service, SettlementService settlements,
            ReservationPage page) {
        this.queries = queries;
        this.service = service;
        this.settlements = settlements;
        this.page = page;
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.strip();
    }

    @GetMapping("/staff/reservations")
    String list(@RequestParam(required = false) String receptionNo, @RequestParam(required = false) String name,
            @RequestParam(required = false) String phone,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate collectionDate,
            @RequestParam(required = false) ReservationStatus status, Model model) {
        String no = blankToNull(receptionNo);
        var criteria = new ReservationQueries.Criteria(no == null ? null : no.toUpperCase(java.util.Locale.ROOT), blankToNull(name),
                blankToNull(phone), collectionDate, status);
        model.addAttribute("c", criteria);
        model.addAttribute("rows", queries.search(criteria));
        model.addAttribute("slots", queries.slots());
        model.addAttribute("statuses", ReservationStatus.values());
        model.addAttribute("settlementDates", settlements.generatedDates());
        return "staff/list";
    }

    @GetMapping("/staff/reservations/{id}")
    String detail(@PathVariable long id, Model model) {
        return render(id, model, null);
    }

    @PostMapping("/staff/reservations/{id}/reduce")
    String reduce(@PathVariable long id, @ModelAttribute ReduceForm form, @AuthenticationPrincipal AccountUser staff, Model model,
            HttpServletResponse res, RedirectAttributes flash) {
        return act(id, model, res, flash, "品目を減らしました。",
                x -> service.reduceItems(x, form.quantities(), staff.actor()));
    }

    @PostMapping("/staff/reservations/{id}/date")
    String date(@PathVariable long id, @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate collectionDate,
            @AuthenticationPrincipal AccountUser staff, Model model, HttpServletResponse res, RedirectAttributes flash) {
        return act(id, model, res, flash, "収集日を変えました。", x -> service.changeDate(x, collectionDate, staff.actor()));
    }

    @PostMapping("/staff/reservations/{id}/cancel")
    String cancel(@PathVariable long id, @AuthenticationPrincipal AccountUser staff, Model model, HttpServletResponse res,
            RedirectAttributes flash) {
        return act(id, model, res, flash, "取り消しました。", x -> service.cancel(x, staff.actor()));
    }

    @PostMapping("/staff/reservations/{id}/refund")
    String refund(@PathVariable long id, @RequestParam int amountYen, @RequestParam String note,
            @AuthenticationPrincipal AccountUser staff, Model model, HttpServletResponse res, RedirectAttributes flash) {
        return act(id, model, res, flash, "返金を受け付けました。", x -> service.staffRefund(x, amountYen, note, staff.actor()));
    }

    @GetMapping("/staff/settlements/{date}.csv")
    ResponseEntity<byte[]> csv(@PathVariable @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
        return ResponseEntity.ok()
                .contentType(new MediaType("text", "csv", java.nio.charset.StandardCharsets.UTF_8))
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        ContentDisposition.attachment().filename("settlement-" + date + ".csv").build().toString())
                .body(settlements.csv(date));
    }

    private String act(long id, Model model, HttpServletResponse res, RedirectAttributes flash, String done, LongConsumer action) {
        try {
            action.accept(id);
        } catch (RuleViolation e) {
            res.setStatus(Messages.status(e).value());
            return render(id, model, Messages.text(e.reason()));
        }
        flash.addFlashAttribute("notice", done);
        return "redirect:/staff/reservations/" + id;
    }

    private String render(long id, Model model, String error) {
        page.fill(model, id);
        model.addAttribute("base", "/staff/reservations/" + id);
        model.addAttribute("error", error);
        return "staff/detail";
    }
}
