package jp.kakuu.bulkywaste.web.resident;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import java.util.List;
import jp.kakuu.bulkywaste.application.reservation.ReferenceData;
import jp.kakuu.bulkywaste.application.reservation.ReservationService;
import jp.kakuu.bulkywaste.application.support.Actor;
import jp.kakuu.bulkywaste.domain.reservation.RuleViolation;
import jp.kakuu.bulkywaste.web.Messages;
import jp.kakuu.bulkywaste.web.security.AccountUser;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PostMapping;

/** 申込の画面（3.1）。住民は /apply、電話を受けた職員は /staff/apply で同じ画面を使う。 */
@Controller
public class ApplyController {

    private final ReservationService service;
    private final ReferenceData ref;

    public ApplyController(ReservationService service, ReferenceData ref) {
        this.service = service;
        this.ref = ref;
    }

    @GetMapping("/")
    String home() {
        return "redirect:/apply";
    }

    @GetMapping({"/apply", "/staff/apply"})
    String form(@ModelAttribute("form") ApplyForm form, Model model, HttpServletRequest req,
            @AuthenticationPrincipal AccountUser user) {
        return render(model, form, staffOf(req, user), null);
    }

    @PostMapping({"/apply", "/staff/apply"})
    String submit(@Valid @ModelAttribute("form") ApplyForm form, BindingResult binding, Model model, HttpServletRequest req,
            HttpServletResponse res, @AuthenticationPrincipal AccountUser user) {
        AccountUser staff = staffOf(req, user);
        if (binding.hasErrors()) {
            res.setStatus(HttpStatus.BAD_REQUEST.value());
            return render(model, form, staff, null);
        }
        try {
            ReservationService.Created created = service.apply(form.toApplication(), staff == null ? Actor.resident() : staff.actor());
            return staff == null ? "redirect:" + ReservationService.confirmPath(created.token()) + "?created"
                    : "redirect:/staff/reservations/" + created.id() + "?created";
        } catch (RuleViolation e) {
            res.setStatus(Messages.status(e).value());
            return render(model, form, staff, Messages.text(e.reason()));
        }
    }

    /** 職員の代理入力は /staff/apply から入ったときだけ（ログインしたまま /apply を開いても住民の申込になる）。 */
    private static AccountUser staffOf(HttpServletRequest req, AccountUser user) {
        return req.getRequestURI().startsWith(req.getContextPath() + "/staff/") ? user : null;
    }

    private String render(Model model, ApplyForm form, AccountUser staff, String error) {
        model.addAttribute("staffMode", staff != null);
        model.addAttribute("action", staff == null ? "/apply" : "/staff/apply");
        model.addAttribute("towns", ref.towns());
        model.addAttribute("items", ref.catalog().acceptedItems());
        model.addAttribute("error", error);
        List<ReservationService.AvailableDate> dates = List.of();
        if (form.getTownId() != null && ref.town(form.getTownId()).isPresent()) {
            ReferenceData.Town town = ref.town(form.getTownId()).orElseThrow();
            model.addAttribute("district", ref.district(town.districtId()));
            dates = service.availableDates(town.id());
        }
        model.addAttribute("dates", dates);
        return "apply";
    }
}
