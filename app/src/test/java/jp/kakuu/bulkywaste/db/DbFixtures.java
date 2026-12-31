package jp.kakuu.bulkywaste.db;

import java.security.SecureRandom;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;

/** 制約の試験で使う、正しい形の行を作る手助け。 */
final class DbFixtures {

    static final String NOW = "2027-04-20 10:00:00+09";
    private static final SecureRandom RANDOM = new SecureRandom();

    private DbFixtures() {
    }

    /** 東・朝日町・2027-05-07（金）に、いす（400円）を quantity 個の申込を作る。 */
    static long reservation(JdbcTemplate jdbc, int quantity) {
        byte[] token = new byte[32];
        RANDOM.nextBytes(token);
        Long id = jdbc.queryForObject("""
                INSERT INTO reservation (reception_no, access_token_hash, channel, status, town_id, district_id,
                    collection_date, applicant_name, address, phone, email, put_out_place, total_items, total_fee_yen,
                    hold_expires_at, created_at, updated_at)
                VALUES (?, ?, 'ONLINE', 'PENDING_PAYMENT', 1, 1, DATE '2027-05-07', '架空 太郎', '朝日町1-2-3',
                    '090-1234-5678', 'taro@example.jp', '玄関前', ?, ?, TIMESTAMPTZ '2027-04-20 10:30:00+09',
                    TIMESTAMPTZ '2027-04-20 10:00:00+09', TIMESTAMPTZ '2027-04-20 10:00:00+09')
                RETURNING id
                """, Long.class, receptionNo(), token, quantity, quantity * 400);
        jdbc.update("INSERT INTO reservation_item (reservation_id, item_id, quantity, unit_fee_yen) VALUES (?, 1, ?, 400)",
                id, quantity);
        return id;
    }

    static long payment(JdbcTemplate jdbc, long reservationId, int amount, boolean current) {
        return jdbc.queryForObject("""
                INSERT INTO payment (reservation_id, provider_payment_id, order_id, amount_yen, status, is_current,
                    provider_occurred_at, verified_at, created_at)
                VALUES (?, ?, 'ORDER', ?, 'SUCCEEDED', ?, TIMESTAMPTZ '2027-04-20 10:05:00+09',
                    TIMESTAMPTZ '2027-04-20 10:06:00+09', TIMESTAMPTZ '2027-04-20 10:00:00+09')
                RETURNING id
                """, Long.class, reservationId, "pay_" + UUID.randomUUID(), amount, current);
    }

    static void refund(JdbcTemplate jdbc, long paymentId, int amount, String status) {
        jdbc.update("""
                INSERT INTO refund (payment_id, request_id, amount_yen, status, reason, requested_at, verified_at)
                VALUES (?, ?, ?, ?, 'CANCELLED', TIMESTAMPTZ '2027-04-21 10:00:00+09',
                    CASE WHEN ? = 'SUCCEEDED' THEN TIMESTAMPTZ '2027-04-21 10:01:00+09' END)
                """, paymentId, UUID.randomUUID(), amount, status, status);
    }

    private static String receptionNo() {
        return "R" + Long.toString(Math.abs(RANDOM.nextLong()), 36).toUpperCase().substring(0, 10);
    }
}
