package jp.kakuu.bulkywaste.web.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.intercept.AuthorizationFilter;
import org.springframework.security.web.header.writers.ReferrerPolicyHeaderWriter.ReferrerPolicy;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * 入口ごとの権限。住民の画面は推測できない URL で守り（ログインなし）、職員・業者は名前とパスワードでログインする。
 * 決済会社の通知は署名で守るため CSRF の対象から外す。それ以外の POST は CSRF トークンが要る。
 */
@Configuration(proxyBeanMethods = false)
public class SecurityConfig {

    static final String PASSWORD_PAGE = "/account/password";

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
        http.authorizeHttpRequests(auth -> auth
                        .requestMatchers("/actuator/health", "/actuator/health/**", "/api/clock").permitAll()
                        .requestMatchers("/", "/apply", "/r/**", "/webhooks/payment", "/login", "/error").permitAll()
                        .requestMatchers("/css/**", "/js/**", "/webjars/**").permitAll()
                        .requestMatchers("/staff/**").hasRole("STAFF")
                        .requestMatchers("/vendor/**").hasRole("VENDOR")
                        .requestMatchers("/account/**").authenticated()
                        .anyRequest().denyAll())
                .formLogin(form -> form.loginPage("/login").successHandler((req, res, auth) ->
                        res.sendRedirect(homeOf(auth))).failureUrl("/login?error").permitAll())
                .logout(logout -> logout.logoutSuccessUrl("/login?logout"))
                .csrf(csrf -> csrf.ignoringRequestMatchers("/webhooks/payment"))
                .headers(h -> h
                        // 確認画面の URL（トークン）を、ほかのサイトへの Referer に載せない
                        .referrerPolicy(r -> r.policy(ReferrerPolicy.NO_REFERRER))
                        .contentSecurityPolicy(c -> c.policyDirectives(
                                "default-src 'self'; form-action 'self' http: https:; frame-ancestors 'none'; base-uri 'none'")))
                .addFilterAfter(new PasswordChangeRequired(), AuthorizationFilter.class);
        return http.build();
    }

    static String homeOf(Authentication auth) {
        if (auth.getPrincipal() instanceof AccountUser u && u.passwordChangeRequired()) {
            return PASSWORD_PAGE;
        }
        return auth.getAuthorities().stream().anyMatch(a -> a.getAuthority().equals("ROLE_VENDOR"))
                ? "/vendor/collections" : "/staff/reservations";
    }

    @Bean
    public PasswordEncoder passwordEncoder() {
        return PasswordEncoderFactories.createDelegatingPasswordEncoder();
    }

    @Bean
    public UserDetailsService userDetailsService(JdbcClient jdbc) {
        return loginId -> jdbc.sql("""
                SELECT id, login_id, display_name, role, password_hash, password_change_required
                  FROM user_account WHERE login_id = ? AND password_hash IS NOT NULL
                """).param(loginId)
                .query((rs, n) -> new AccountUser(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getString(5),
                        rs.getBoolean(6)))
                .optional().orElseThrow(() -> new UsernameNotFoundException(loginId));
    }

    /** 初回のパスワードのままでは、パスワードの変更とログアウト以外の画面を開かせない。 */
    static final class PasswordChangeRequired extends OncePerRequestFilter {

        @Override
        protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, FilterChain chain)
                throws ServletException, IOException {
            Authentication auth = SecurityContextHolder.getContext().getAuthentication();
            String path = req.getRequestURI().substring(req.getContextPath().length());
            if (auth != null && auth.getPrincipal() instanceof AccountUser u && u.passwordChangeRequired()
                    && (path.startsWith("/staff/") || path.startsWith("/vendor/"))) {
                res.sendRedirect(req.getContextPath() + PASSWORD_PAGE);
                return;
            }
            chain.doFilter(req, res);
        }
    }
}
