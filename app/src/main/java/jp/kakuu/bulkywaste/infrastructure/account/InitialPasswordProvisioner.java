package jp.kakuu.bulkywaste.infrastructure.account;

import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * パスワード未設定（NULL）の初期アカウントに、環境変数 INITIAL_ACCOUNT_PASSWORD の値を
 * ハッシュにして設定する。値はリポジトリに置かない。初回ログインで変更を求める印を立てる。
 */
@Component
public class InitialPasswordProvisioner implements ApplicationRunner {

    static final int MIN_LENGTH = 12;
    private static final Logger LOG = LoggerFactory.getLogger(InitialPasswordProvisioner.class);

    private final JdbcTemplate jdbc;
    private final PasswordEncoder encoder;
    private final String initialPassword;

    public InitialPasswordProvisioner(JdbcTemplate jdbc, PasswordEncoder encoder,
            @Value("${app.initial-account-password:}") String initialPassword) {
        if (!initialPassword.isEmpty() && initialPassword.length() < MIN_LENGTH) {
            throw new IllegalStateException("INITIAL_ACCOUNT_PASSWORD は " + MIN_LENGTH + " 文字以上にしてください");
        }
        this.jdbc = jdbc;
        this.encoder = encoder;
        this.initialPassword = initialPassword;
    }

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        List<Long> ids = jdbc.queryForList(
                "SELECT id FROM user_account WHERE password_hash IS NULL ORDER BY id FOR UPDATE", Long.class);
        if (ids.isEmpty()) {
            return;
        }
        if (initialPassword.isEmpty()) {
            LOG.warn("INITIAL_ACCOUNT_PASSWORD が未設定のため、{} 件のアカウントはログインできません", ids.size());
            return;
        }
        for (Long id : ids) {
            jdbc.update("UPDATE user_account SET password_hash = ?, password_change_required = true WHERE id = ?",
                    encoder.encode(initialPassword), id);
        }
        LOG.info("{} 件の初期アカウントにパスワードを設定しました", ids.size());
    }
}
