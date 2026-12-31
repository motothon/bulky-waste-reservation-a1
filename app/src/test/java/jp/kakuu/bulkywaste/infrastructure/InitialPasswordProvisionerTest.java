package jp.kakuu.bulkywaste.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import jp.kakuu.bulkywaste.infrastructure.account.InitialPasswordProvisioner;
import jp.kakuu.bulkywaste.support.IntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;

@IntegrationTest
class InitialPasswordProvisionerTest {

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    PasswordEncoder encoder;

    @Test
    void 起動時に環境変数のパスワードをハッシュで設定し変更を求める() {
        List<String> hashes = jdbc.queryForList(
                "SELECT password_hash FROM user_account WHERE password_change_required ORDER BY id", String.class);
        assertThat(hashes).hasSize(5).doesNotContainNull().doesNotHaveDuplicates();
        assertThat(hashes).allSatisfy(h -> {
            assertThat(h).doesNotContain(IntegrationTest.TEST_INITIAL_PASSWORD);
            assertThat(encoder.matches(IntegrationTest.TEST_INITIAL_PASSWORD, h)).isTrue();
        });
    }

    @Test
    void 短すぎる初期パスワードでは起動しない() {
        assertThatThrownBy(() -> new InitialPasswordProvisioner(jdbc, encoder, "short"))
                .isInstanceOf(IllegalStateException.class);
    }
}
