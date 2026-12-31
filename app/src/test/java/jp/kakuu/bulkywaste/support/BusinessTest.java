package jp.kakuu.bulkywaste.support;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.HexFormat;
import java.util.Map;
import java.util.UUID;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import javax.sql.DataSource;
import jp.kakuu.bulkywaste.application.reservation.ReservationService;
import jp.kakuu.bulkywaste.application.support.Actor;
import jp.kakuu.bulkywaste.web.security.AccountUser;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

/** 業務の結合試験の土台。毎回、業務の表を空にし、時計・決済会社・メールの代わりを初めの状態へ戻す。 */
@IntegrationTest
@AutoConfigureMockMvc
public abstract class BusinessTest {

    public static final int ASAHI = 1;      // 東・朝日町（火曜・金曜）
    public static final int KAWAKAMI = 5;   // 西・川上町（月曜・木曜）
    public static final int CHAIR = 1;      // いす 400 円
    public static final int BICYCLE = 10;   // 自転車 800 円
    public static final int CHEST = 16;     // たんす 1200 円
    public static final int TV = 91;        // テレビ（受け付けない）
    public static final LocalDate MAY7 = LocalDate.of(2027, 5, 7);  // 東の収集日（金）

    @Autowired
    protected ReservationService reservations;
    @Autowired
    protected TestDoubles.MutableClock clock;
    @Autowired
    protected TestDoubles.FakePaymentProvider provider;
    @Autowired
    protected TestDoubles.FakeMail mail;
    @Autowired
    protected JdbcTemplate jdbc;
    @Autowired
    protected DataSource dataSource;
    @Autowired
    protected MockMvc mvc;
    @Autowired
    protected UserDetailsService users;
    @Autowired
    protected jp.kakuu.bulkywaste.application.support.AfterCommit afterCommit;

    /** 取引の確定後に裏で送るもの（メール・返金）が済むまで待つ。 */
    protected void settle() {
        try {
            if (!afterCommit.awaitIdle(java.time.Duration.ofSeconds(20))) {
                throw new AssertionError("取引の確定後の処理が終わらない");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AssertionError(e);
        }
    }

    @BeforeEach
    void resetWorld() {
        settle();
        BusinessData.clear(dataSource);
        jdbc.update("UPDATE user_account SET password_change_required = true");
        clock.reset();
        provider.reset();
        mail.reset();
    }

    @AfterEach
    void cleanUp() {
        settle();
        BusinessData.clear(dataSource);
        clock.reset();
    }

    protected AccountUser account(String loginId) {
        return (AccountUser) users.loadUserByUsername(loginId);
    }

    protected Actor staff() {
        return account("staff01").actor();
    }

    protected ReservationService.Application application(int town, LocalDate date, Map<Integer, Integer> items) {
        return new ReservationService.Application(town, date, items, "架空 太郎", "1-2-3", "090-1234-5678", "taro@example.jp", "玄関前");
    }

    protected ReservationService.Created apply(int town, LocalDate date, Map<Integer, Integer> items) {
        return reservations.apply(application(town, date, items), Actor.resident());
    }

    /** 支払を始め、決済会社で status にし、その通知を届ける。返り値は決済会社の payment_id。 */
    protected String pay(long reservationId, String status) throws Exception {
        String paymentId = startPayment(reservationId);
        provider.complete(paymentId, status);
        deliver(event(paymentId, "payment." + status));
        settle();
        return paymentId;
    }

    protected String startPayment(long reservationId) {
        String payUrl = reservations.startPayment(reservationId, "http://localhost/r/x", Actor.resident());
        return payUrl.substring(payUrl.lastIndexOf('/') + 1);
    }

    protected String event(String paymentId, String type) {
        long amount = provider.payments.get(paymentId).amount;
        return """
                {"event_id":"evt_%s","type":"%s","payment_id":"%s","order_id":"BW","amount":%d,"occurred_at":"2027-04-20T01:00:00Z"}"""
                .formatted(UUID.randomUUID().toString().replace("-", ""), type, paymentId, amount);
    }

    protected MvcResult deliver(String body) throws Exception {
        settle();
        MvcResult result = mvc.perform(post("/webhooks/payment").contentType(MediaType.APPLICATION_JSON)
                .header("X-Signature", sign(body)).content(body.getBytes(StandardCharsets.UTF_8))).andReturn();
        settle();
        return result;
    }

    public static String sign(String body) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(IntegrationTest.TEST_WEBHOOK_SECRET.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        return HexFormat.of().formatHex(mac.doFinal(body.getBytes(StandardCharsets.UTF_8)));
    }

    protected String status(long reservationId) {
        settle();
        return jdbc.queryForObject("SELECT status FROM reservation WHERE id = ?", String.class, reservationId);
    }

    protected int[] slot(int districtId, LocalDate date) {
        settle();
        return jdbc.queryForObject(
                "SELECT reserved_count, reserved_items FROM collection_slot WHERE district_id = ? AND collection_date = ?",
                (rs, n) -> new int[] {rs.getInt(1), rs.getInt(2)}, districtId, date);
    }

    /** 申込の返金（理由, 金額, 状態）の一覧。 */
    protected java.util.List<String> refunds(long reservationId) {
        settle();
        return jdbc.queryForList("""
                SELECT f.reason || ':' || f.amount_yen || ':' || f.status FROM refund f JOIN payment p ON p.id = f.payment_id
                 WHERE p.reservation_id = ? ORDER BY f.id
                """, String.class, reservationId);
    }

    protected java.util.List<String> mailSubjects() {
        settle();
        return mail.sent.stream().map(m -> m.subject().replaceAll("（受付番号.*", "").replace("【架空市】", "")).toList();
    }
}
