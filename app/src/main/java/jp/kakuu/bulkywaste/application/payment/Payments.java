package jp.kakuu.bulkywaste.application.payment;

import java.time.Instant;
import java.util.Optional;
import jp.kakuu.bulkywaste.application.support.Sql;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** 支払の行（Q-4: 1 件の申込に支払は複数あり得るが、有効なのは最新の 1 つだけ）。 */
@Component
public class Payments {

    public record Payment(long id, long reservationId, String providerPaymentId, int amountYen, String status, boolean current,
            int refundCommittedYen) {

        /** まだ返せる額（返金の累計は FAILED を除いて DB が数える）。 */
        public int refundableYen() {
            return "SUCCEEDED".equals(status) ? amountYen - refundCommittedYen : 0;
        }
    }

    private static final String COLUMNS =
            "id, reservation_id, provider_payment_id, amount_yen, status, is_current, refund_committed_yen";

    private final JdbcClient jdbc;

    public Payments(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    private static Payment map(java.sql.ResultSet rs, int n) throws java.sql.SQLException {
        return new Payment(rs.getLong("id"), rs.getLong("reservation_id"), rs.getString("provider_payment_id"),
                rs.getInt("amount_yen"), rs.getString("status"), rs.getBoolean("is_current"), rs.getInt("refund_committed_yen"));
    }

    public Optional<Payment> byProviderId(String providerPaymentId) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM payment WHERE provider_payment_id = ?").param(providerPaymentId)
                .query(Payments::map).optional();
    }

    public Payment lock(long id) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM payment WHERE id = ? FOR UPDATE").param(id).query(Payments::map).single();
    }

    /** 申込の有効な支払で、支払済みのもの（返金の元）。 */
    public Optional<Payment> currentSucceeded(long reservationId) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM payment WHERE reservation_id = ? AND is_current AND status = 'SUCCEEDED'")
                .param(reservationId).query(Payments::map).optional();
    }

    /** 有効な支払を外す（金額が変わった・やり直す）。外した支払に後から入金が届いたら全額を返す（Q-4）。 */
    public void retireCurrent(long reservationId) {
        jdbc.sql("UPDATE payment SET is_current = false WHERE reservation_id = ? AND is_current").param(reservationId).update();
    }

    public long insertCurrent(long reservationId, String providerPaymentId, String orderId, int amountYen, Instant now) {
        return jdbc.sql("""
                INSERT INTO payment (reservation_id, provider_payment_id, order_id, amount_yen, status, is_current, created_at)
                VALUES (?, ?, ?, ?, 'PENDING', true, ?) RETURNING id
                """).params(reservationId, providerPaymentId, orderId, amountYen, Sql.ts(now)).query(Long.class).single();
    }
}
