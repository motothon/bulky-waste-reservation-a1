package jp.kakuu.bulkywaste.web.vendor;

import jakarta.servlet.http.HttpServletResponse;
import jp.kakuu.bulkywaste.application.collection.CollectionService;
import jp.kakuu.bulkywaste.domain.reservation.RuleViolation;
import jp.kakuu.bulkywaste.web.Messages;
import jp.kakuu.bulkywaste.web.security.AccountUser;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

/** 業者の収集リスト（3.5）。自社の地区の 7 日先までだけ。メールアドレスと金額は出さない。 */
@Controller
public class VendorController {

    private final CollectionService collections;

    public VendorController(CollectionService collections) {
        this.collections = collections;
    }

    @GetMapping("/vendor/collections")
    String list(@AuthenticationPrincipal AccountUser vendor, Model model) {
        return render(vendor, model, null);
    }

    @PostMapping("/vendor/collections/{id}/result")
    String record(@PathVariable long id, @RequestParam CollectionService.Result result, @AuthenticationPrincipal AccountUser vendor,
            Model model, HttpServletResponse res, RedirectAttributes flash) {
        try {
            collections.record(vendor.id(), id, result);
        } catch (RuleViolation e) {
            res.setStatus(Messages.status(e).value());
            return render(vendor, model, Messages.text(e.reason()));
        }
        flash.addFlashAttribute("notice", "収集の結果を登録しました。");
        return "redirect:/vendor/collections";
    }

    private String render(AccountUser vendor, Model model, String error) {
        model.addAttribute("vendorName", vendor.displayName());
        model.addAttribute("entries", collections.list(vendor.id()));
        model.addAttribute("error", error);
        return "vendor/list";
    }
}
