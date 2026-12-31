package jp.kakuu.bulkywaste.support;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;

/** 実 DB（Testcontainers）でアプリ全体を起動する試験。設定を揃えて Spring の文脈を使い回す。 */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
            "app.clock.start-at=2027-04-28T16:59:00+09:00",
            "app.clock.frozen=true",
            "app.initial-account-password=" + IntegrationTest.TEST_INITIAL_PASSWORD
        })
@Import(PostgresTestConfig.class)
public @interface IntegrationTest {

    /** 試験用コンテナの中だけで使う値。本番・ローカル起動の値は環境変数で渡す。 */
    String TEST_INITIAL_PASSWORD = "test-only-initial-password";
}
