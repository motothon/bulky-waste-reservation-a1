package jp.kakuu.bulkywaste.web.resident;

import jakarta.servlet.http.HttpServletResponse;
import java.time.LocalDate;
import java.util.Map;
import java.util.function.LongConsumer;
import jp.kakuu.bulkywaste.application.reservation.ReservationService;
import jp.kakuu.bulkywaste.application.reservation.Reservations;
import jp.kakuu.bulkywaste.application.support.Actor;
import jp.kakuu.bulkywaste.application.support.NotFoundException;
import jp.kakuu.bulkywaste.domain.reservation.RuleViolation;
import jp.kakuu.bulkywaste.web.Messages;
import jp.kakuu.bulkywaste.web.ReservationPage;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

/**
 * 申込の確認画面（3.2）。申し込んだ人だけに届く、推測できない URL（32 バイトの乱数）で開く。
 * 支払・品目を減らす・収集日を変える・取消ができる。
 */
@Controller
public class ReservationPageController {

    /** 品目を減らす画面の入力（品目 id → 減らした後の個数）。 */
    public static class ReduceForm {
        private Map<Integer, Integer> qty = new java.util.HashMap<>();

        public Map<Integer, Integer> getQty() {
            return qty;
        }

        public void setQty(Map<Integer, Integer> qty) {
            this.qty = qty;
        }

        public Map<Integer, Integer> quantities() {
            Map<Integer, Integer> q = new java.util.HashMap<>();
            qty.forEach((k, v) -> q.put(k, v == null ? 0 : v));
            return q;
        }
    }

    private final ReservationService service;
    private final Reservations reservations;
    private final ReservationPage page;
    private final String publicBaseUrl;

    public ReservationPageController(ReservationService service, Reservations reservations, ReservationPage page,
            @Value("${app.public-base-url}") String publicBaseUrl) {
        this.service = service;
        this.reservations = reservations;
        this.page = page;
        this.publicBaseUrl = publicBaseUrl;
    }

    private long idOf(String token) {
        if (token.length() != 43) {
            throw new NotFoundException("reservation");
        }
        return reservations.idByToken(token).orElseThrow(() -> new NotFoundException("reservation"));
    }

    @GetMapping("/r/{token}")
    String show(@PathVariable String token, Model model, HttpServletResponse res) {
        return render(token, model, res, null);
    }

    @PostMapping("/r/{token}/pay")
    String pay(@PathVariable String token, Model model, HttpServletResponse res) {
        long id = idOf(token);
        try {
            return "redirect:" + service.startPayment(id, publicBaseUrl + ReservationService.confirmPath(token), Actor.resident());
        } catch (RuleViolation e) {
            return failed(token, model, res, e);
        }
    }

    @PostMapping("/r/{token}/reduce")
    String reduce(@PathVariable String token, @ModelAttribute ReduceForm form, Model model, HttpServletResponse res,
            RedirectAttributes flash) {
        return act(token, model, res, flash, "品目を減らしました。", id -> service.reduceItems(id, form.quantities(), Actor.resident()));
    }

    @PostMapping("/r/{token}/date")
    String date(@PathVariable String token, @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate collectionDate,
            Model model, HttpServletResponse res, RedirectAttributes flash) {
        return act(token, model, res, flash, "収集日を変えました。", id -> service.changeDate(id, collectionDate, Actor.resident()));
    }

    @PostMapping("/r/{token}/cancel")
    String cancel(@PathVariable String token, Model model, HttpServletResponse res, RedirectAttributes flash) {
        return act(token, model, res, flash, "申し込みを取り消しました。", id -> service.cancel(id, Actor.resident()));
    }

    private String act(String token, Model model, HttpServletResponse res, RedirectAttributes flash, String done, LongConsumer action) {
        long id = idOf(token);
        try {
            action.accept(id);
        } catch (RuleViolation e) {
            return failed(token, model, res, e);
        }
        flash.addFlashAttribute("notice", done);
        return "redirect:" + ReservationService.confirmPath(token);
    }

    private String failed(String token, Model model, HttpServletResponse res, RuleViolation e) {
        res.setStatus(Messages.status(e).value());
        return render(token, model, res, Messages.text(e.reason()));
    }

    private String render(String token, Model model, HttpServletResponse res, String error) {
        page.fill(model, idOf(token));
        res.setHeader("Cache-Control", "no-store");
        model.addAttribute("base", ReservationService.confirmPath(token));
        model.addAttribute("error", error);
        return "reservation";
    }
}
