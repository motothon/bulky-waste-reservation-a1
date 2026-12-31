package jp.kakuu.bulkywaste.web.security;

import jakarta.servlet.http.HttpServletResponse;
import jp.kakuu.bulkywaste.application.account.AccountService;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;

/** ログイン画面と、初回のパスワード変更。 */
@Controller
public class AccountController {

    private final AccountService accounts;

    public AccountController(AccountService accounts) {
        this.accounts = accounts;
    }

    @GetMapping("/login")
    String login() {
        return "login";
    }

    @GetMapping(SecurityConfig.PASSWORD_PAGE)
    String passwordForm(@AuthenticationPrincipal AccountUser user, Model model) {
        model.addAttribute("required", user.passwordChangeRequired());
        return "password";
    }

    @PostMapping(SecurityConfig.PASSWORD_PAGE)
    String change(@RequestParam String current, @RequestParam String next, @AuthenticationPrincipal AccountUser user, Model model,
            jakarta.servlet.http.HttpServletRequest req, HttpServletResponse res) {
        AccountService.ChangeResult result = accounts.change(user.id(), current, next);
        if (result != AccountService.ChangeResult.CHANGED) {
            res.setStatus(HttpStatus.BAD_REQUEST.value());
            model.addAttribute("required", user.passwordChangeRequired());
            model.addAttribute("error", switch (result) {
                case WRONG_CURRENT -> "今のパスワードが違います。";
                case TOO_SHORT -> "新しいパスワードは " + AccountService.MIN_LENGTH + " 文字以上にしてください。";
                case SAME_AS_CURRENT -> "今と違うパスワードにしてください。";
                case CHANGED -> throw new IllegalStateException();
            });
            return "password";
        }
        AccountUser updated = user.passwordChanged();
        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(updated, null, updated.getAuthorities()));
        SecurityContextHolder.setContext(context);
        new HttpSessionSecurityContextRepository().saveContext(context, req, res);
        return "redirect:" + SecurityConfig.homeOf(context.getAuthentication());
    }
}
