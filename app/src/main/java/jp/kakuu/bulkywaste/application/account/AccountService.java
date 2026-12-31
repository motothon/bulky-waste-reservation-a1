package jp.kakuu.bulkywaste.application.account;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 職員・業者のパスワードの変更（初回ログインで必須、PR #1 の初期アカウント）。 */
@Service
public class AccountService {

    public static final int MIN_LENGTH = 12;

    public enum ChangeResult { CHANGED, WRONG_CURRENT, TOO_SHORT, SAME_AS_CURRENT }

    private final JdbcClient jdbc;
    private final PasswordEncoder encoder;

    public AccountService(JdbcClient jdbc, PasswordEncoder encoder) {
        this.jdbc = jdbc;
        this.encoder = encoder;
    }

    @Transactional
    public ChangeResult change(long userId, String current, String next) {
        String hash = jdbc.sql("SELECT password_hash FROM user_account WHERE id = ? FOR UPDATE").param(userId).query(String.class)
                .single();
        if (!encoder.matches(current, hash)) {
            return ChangeResult.WRONG_CURRENT;
        }
        if (next.length() < MIN_LENGTH) {
            return ChangeResult.TOO_SHORT;
        }
        if (next.equals(current)) {
            return ChangeResult.SAME_AS_CURRENT;
        }
        jdbc.sql("UPDATE user_account SET password_hash = ?, password_change_required = false WHERE id = ?")
                .params(encoder.encode(next), userId).update();
        return ChangeResult.CHANGED;
    }
}
