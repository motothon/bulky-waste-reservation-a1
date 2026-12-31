package jp.kakuu.bulkywaste.support;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;

/**
 * 実 DB（Testcontainers）でアプリ全体を起動する試験。設定を揃えて Spring の文脈を使い回す。
 * 自動で動く処理（@Scheduled）は止め、試験から直接呼ぶ。止めた処理が本当に動くことは compose 一式の通しの試験で確かめる。
 */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
            "app.clock.start-at=2027-04-28T16:59:00+09:00",
            "app.clock.frozen=true",
            "app.initial-account-password=" + IntegrationTest.TEST_INITIAL_PASSWORD,
            "app.payment.webhook-secret=" + IntegrationTest.TEST_WEBHOOK_SECRET,
            "app.jobs.enabled=false"
        })
@Import({PostgresTestConfig.class, TestDoubles.class})
public @interface IntegrationTest {

    /** 試験用コンテナの中だけで使う値。本番・ローカル起動の値は環境変数で渡す。 */
    String TEST_INITIAL_PASSWORD = "test-only-initial-password";

    String TEST_WEBHOOK_SECRET = "test-only-webhook-secret";
}
