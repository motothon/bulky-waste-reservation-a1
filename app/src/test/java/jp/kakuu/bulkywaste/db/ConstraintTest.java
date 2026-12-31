package jp.kakuu.bulkywaste.db;

import static jp.kakuu.bulkywaste.db.SqlStates.CHECK_VIOLATION;
import static jp.kakuu.bulkywaste.db.SqlStates.FOREIGN_KEY_VIOLATION;
import static jp.kakuu.bulkywaste.db.SqlStates.INSUFFICIENT_PRIVILEGE;
import static jp.kakuu.bulkywaste.db.SqlStates.NOT_NULL_VIOLATION;
import static jp.kakuu.bulkywaste.db.SqlStates.UNIQUE_VIOLATION;
import static jp.kakuu.bulkywaste.db.SqlStates.assertRejected;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;
import jp.kakuu.bulkywaste.support.IntegrationTest;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

/** 違反するデータを入れると実 DB が拒否すること（制約ごとに代表 1 件と、通る側の対照）。 */
@IntegrationTest
@Transactional
class ConstraintTest {

    @Autowired
    JdbcTemplate jdbc;

    private String slotUsage() {
        return jdbc.queryForObject(
                "SELECT reserved_count || '/' || reserved_items FROM collection_slot"
                        + " WHERE district_id = 1 AND collection_date = '2027-05-07'",
                String.class);
    }

    @Nested
    class 有効な支払は申込ごとに最大1つ_Q4 {
        @Test
        void 有効な支払を2つ作ると拒否する() {
            long r = DbFixtures.reservation(jdbc, 1);
            DbFixtures.payment(jdbc, r, 400, true);
            assertRejected(UNIQUE_VIOLATION, () -> DbFixtures.payment(jdbc, r, 400, true));
        }

        @Test
        void 無効にした古い支払は何件あってもよい() {
            long r = DbFixtures.reservation(jdbc, 1);
            DbFixtures.payment(jdbc, r, 400, false);
            DbFixtures.payment(jdbc, r, 400, false);
            DbFixtures.payment(jdbc, r, 400, true);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM payment WHERE reservation_id = ?", Integer.class, r)).isEqualTo(3);
        }
    }

    @Nested
    class 決済通知のevent_idは1回だけ_別紙4 {
        private static final String INSERT = """
                INSERT INTO payment_event (event_id, event_type, provider_payment_id, order_id, amount_yen, occurred_at,
                    received_at, raw_body)
                VALUES ('evt_1', 'payment.succeeded', 'pay_1', 'R1', 400, now(), now(), '{}')
                """;

        @Test
        void 同じevent_idを2回入れると拒否する() {
            jdbc.update(INSERT);
            assertRejected(UNIQUE_VIOLATION, () -> jdbc.update(INSERT));
        }

        @Test
        void ON_CONFLICT_DO_NOTHINGなら2回目は0行で処理済みと分かる() {
            assertThat(jdbc.update(INSERT + " ON CONFLICT (event_id) DO NOTHING")).isEqualTo(1);
            assertThat(jdbc.update(INSERT + " ON CONFLICT (event_id) DO NOTHING")).isZero();
        }
    }

    @Nested
    class 返金のrequest_idと支払ごとの返金上限_Q4_別紙4 {
        @Test
        void 同じrequest_idの返金を2回入れると拒否する() {
            long p = DbFixtures.payment(jdbc, DbFixtures.reservation(jdbc, 2), 800, true);
            UUID requestId = UUID.randomUUID();
            String sql = """
                    INSERT INTO refund (payment_id, request_id, amount_yen, status, reason, requested_at)
                    VALUES (?, ?, 100, 'REQUESTED', 'CANCELLED', now())
                    """;
            jdbc.update(sql, p, requestId);
            assertRejected(UNIQUE_VIOLATION, () -> jdbc.update(sql, p, requestId));
        }

        @Test
        void 返金の累計が支払額ちょうどまでは通り_超えると拒否する() {
            long p = DbFixtures.payment(jdbc, DbFixtures.reservation(jdbc, 3), 1200, true);
            DbFixtures.refund(jdbc, p, 400, "SUCCEEDED");
            DbFixtures.refund(jdbc, p, 800, "REQUESTED");
            assertThat(jdbc.queryForObject("SELECT refund_committed_yen FROM payment WHERE id = ?", Integer.class, p)).isEqualTo(1200);
            assertRejected(CHECK_VIOLATION, () -> DbFixtures.refund(jdbc, p, 1, "REQUESTED"));
        }

        @Test
        void 返金されていないと確かめた返金は上限の累計から外れる() {
            long p = DbFixtures.payment(jdbc, DbFixtures.reservation(jdbc, 1), 400, true);
            DbFixtures.refund(jdbc, p, 400, "FAILED");
            DbFixtures.refund(jdbc, p, 400, "REQUESTED");
            assertThat(jdbc.queryForObject("SELECT refund_committed_yen FROM payment WHERE id = ?", Integer.class, p)).isEqualTo(400);
        }

        @Test
        void 上限の累計列を直接書き換えて支払額を超えることもできない() {
            long p = DbFixtures.payment(jdbc, DbFixtures.reservation(jdbc, 1), 400, true);
            assertRejected(CHECK_VIOLATION, () -> jdbc.update("UPDATE payment SET refund_committed_yen = 401 WHERE id = ?", p));
        }

        @Test
        void 返金した後に累計列を0に戻して上限を空けることはできない() {
            long p = DbFixtures.payment(jdbc, DbFixtures.reservation(jdbc, 1), 400, true);
            DbFixtures.refund(jdbc, p, 400, "REQUESTED");
            assertRejected(CHECK_VIOLATION, () -> jdbc.update("UPDATE payment SET refund_committed_yen = 0 WHERE id = ?", p));
        }

        @Test
        void 支払済みの支払額を後から増やして上限を広げることはできない() {
            long p = DbFixtures.payment(jdbc, DbFixtures.reservation(jdbc, 1), 400, true);
            assertRejected(CHECK_VIOLATION, () -> jdbc.update("UPDATE payment SET amount_yen = 100000 WHERE id = ?", p));
        }

        @Test
        void 確かめた返金の結果は変えられず_返金の記録は消せない() {
            long p = DbFixtures.payment(jdbc, DbFixtures.reservation(jdbc, 1), 400, true);
            DbFixtures.refund(jdbc, p, 400, "SUCCEEDED");
            assertRejected(CHECK_VIOLATION, () -> jdbc.update(
                    "UPDATE refund SET status = 'FAILED', verified_at = NULL WHERE payment_id = ?", p));
        }

        @Test
        void 返金の記録は削除できない() {
            long p = DbFixtures.payment(jdbc, DbFixtures.reservation(jdbc, 1), 400, true);
            DbFixtures.refund(jdbc, p, 400, "SUCCEEDED");
            assertRejected(INSUFFICIENT_PRIVILEGE, () -> jdbc.update("DELETE FROM refund WHERE payment_id = ?", p));
        }
    }

    @Nested
    class 金額は円の整数で負にならない {
        @Test
        void 負の支払額を拒否する() {
            long r = DbFixtures.reservation(jdbc, 1);
            assertRejected(CHECK_VIOLATION, () -> DbFixtures.payment(jdbc, r, -400, true));
        }

        @Test
        void 負の返金額を拒否する() {
            long p = DbFixtures.payment(jdbc, DbFixtures.reservation(jdbc, 1), 400, true);
            assertRejected(CHECK_VIOLATION, () -> DbFixtures.refund(jdbc, p, -1, "REQUESTED"));
        }

        @Test
        void 小数の文字列は整数の列に入らない() {
            long r = DbFixtures.reservation(jdbc, 1);
            assertRejected("22P02", () -> jdbc.update("""
                    INSERT INTO payment (reservation_id, provider_payment_id, order_id, amount_yen, status, is_current, created_at)
                    VALUES (?, 'pay_x', 'R', '400.5', 'PENDING', true, now())
                    """, r));
        }
    }

    @Nested
    class 申込の合計個数は10個まで_依頼書3_1 {
        @Test
        void 合計個数10は通る() {
            long r = DbFixtures.reservation(jdbc, 10);
            jdbc.execute("SET CONSTRAINTS ALL IMMEDIATE");
            assertThat(jdbc.queryForObject("SELECT total_items FROM reservation WHERE id = ?", Integer.class, r)).isEqualTo(10);
        }

        @Test
        void 合計個数11は拒否する() {
            assertRejected(CHECK_VIOLATION, () -> DbFixtures.reservation(jdbc, 11));
        }

        @Test
        void 明細の個数の和が合計個数と食い違うと拒否する() {
            long r = DbFixtures.reservation(jdbc, 10);
            jdbc.update("INSERT INTO reservation_item (reservation_id, item_id, quantity, unit_fee_yen) VALUES (?, 2, 1, 400)", r);
            assertRejected(CHECK_VIOLATION, () -> jdbc.execute("SET CONSTRAINTS ALL IMMEDIATE"));
        }

        @Test
        void 明細を別の申込へ付け替えて元の申込の合計を食い違わせることはできない() {
            long a = DbFixtures.reservation(jdbc, 1);
            jdbc.update("INSERT INTO reservation_item (reservation_id, item_id, quantity, unit_fee_yen) VALUES (?, 2, 1, 400)", a);
            jdbc.update("UPDATE reservation SET total_items = 2, total_fee_yen = 800 WHERE id = ?", a);
            long b = DbFixtures.reservation(jdbc, 1);
            jdbc.execute("SET CONSTRAINTS ALL IMMEDIATE");
            jdbc.execute("SET CONSTRAINTS ALL DEFERRED");
            // a の座いすを b へ移し、b の合計だけ直す: b は一致するが、a は合計 2 個のまま明細 1 個になる
            assertRejected(CHECK_VIOLATION, () -> {
                jdbc.update("UPDATE reservation SET total_items = 2, total_fee_yen = 800 WHERE id = ?", b);
                jdbc.update("UPDATE reservation_item SET reservation_id = ? WHERE reservation_id = ? AND item_id = 2", b, a);
                jdbc.execute("SET CONSTRAINTS ALL IMMEDIATE");
            });
        }

        @Test
        void 明細の単価は別紙2の表の金額でなければならない() {
            long r = DbFixtures.reservation(jdbc, 1);
            // 食器棚（2,000円）を 1 円で入れる
            jdbc.update("UPDATE reservation SET total_items = 2, total_fee_yen = 401 WHERE id = ?", r);
            assertRejected(FOREIGN_KEY_VIOLATION, () -> jdbc.update(
                    "INSERT INTO reservation_item (reservation_id, item_id, quantity, unit_fee_yen) VALUES (?, 19, 1, 1)", r));
        }

        @Test
        void 受け付けない品目テレビは明細に入れられない() {
            long r = DbFixtures.reservation(jdbc, 1);
            assertRejected(FOREIGN_KEY_VIOLATION, () -> jdbc.update(
                    "INSERT INTO reservation_item (reservation_id, item_id, quantity, unit_fee_yen) VALUES (?, 91, 1, 400)", r));
        }
    }

    @Nested
    class 決済会社の時刻と市が確かめた時刻を別々に持つ_Q5 {
        @Test
        void 支払済みなのに市が確かめた時刻が無ければ拒否する() {
            long r = DbFixtures.reservation(jdbc, 1);
            assertRejected(CHECK_VIOLATION, () -> jdbc.update("""
                    INSERT INTO payment (reservation_id, provider_payment_id, order_id, amount_yen, status, is_current,
                        provider_occurred_at, verified_at, created_at)
                    VALUES (?, 'pay_q5', 'R', 400, 'SUCCEEDED', true, now(), NULL, now())
                    """, r));
        }

        @Test
        void 二つの時刻は日付が違っても別々に残る() {
            long r = DbFixtures.reservation(jdbc, 1);
            jdbc.update("""
                    INSERT INTO payment (reservation_id, provider_payment_id, order_id, amount_yen, status, is_current,
                        provider_occurred_at, verified_at, created_at)
                    VALUES (?, 'pay_q5b', 'R', 400, 'SUCCEEDED', true,
                        TIMESTAMPTZ '2027-05-07 23:50:00+09', TIMESTAMPTZ '2027-05-08 02:00:00+09', now())
                    """, r);
            assertThat(jdbc.queryForObject("""
                    SELECT (provider_occurred_at AT TIME ZONE 'Asia/Tokyo')::date || '/' || (verified_at AT TIME ZONE 'Asia/Tokyo')::date
                      FROM payment WHERE provider_payment_id = 'pay_q5b'
                    """, String.class)).isEqualTo("2027-05-07/2027-05-08");
        }
    }

    @Nested
    class 監査ログはだれが_いつ_何をしたかが必須_依頼書6章 {
        private static final String INSERT = """
                INSERT INTO audit_log (occurred_at, actor_type, actor_user_id, action, target_type, target_id)
                VALUES (?::timestamptz, ?, ?, ?, 'RESERVATION', 'R1')
                """;

        @Test
        void 職員の操作は利用者が無ければ拒否する() {
            assertRejected(CHECK_VIOLATION, () -> jdbc.update(INSERT, DbFixtures.NOW, "STAFF", null, "CANCEL_RESERVATION"));
        }

        @Test
        void いつが無ければ拒否する() {
            assertRejected(NOT_NULL_VIOLATION, () -> jdbc.update(INSERT, null, "SYSTEM", null, "EXPIRE_HOLD"));
        }

        @Test
        void 何をしたかが無ければ拒否する() {
            assertRejected(NOT_NULL_VIOLATION, () -> jdbc.update(INSERT, DbFixtures.NOW, "RESIDENT", null, null));
        }

        @Test
        void 監査ログはTRUNCATEでも消せない() {
            assertRejected(INSUFFICIENT_PRIVILEGE, () -> jdbc.execute("TRUNCATE audit_log"));
        }

        @Test
        void 記録した監査ログは書き換えられない() {
            Long staff = jdbc.queryForObject("SELECT id FROM user_account WHERE login_id = 'staff01'", Long.class);
            jdbc.update(INSERT, DbFixtures.NOW, "STAFF", staff, "CANCEL_RESERVATION");
            assertRejected(INSUFFICIENT_PRIVILEGE, () -> jdbc.update("UPDATE audit_log SET action = 'NOTHING'"));
        }
    }

    @Nested
    class そのほかの書けなくした状態 {
        @Test
        void 申込の明細はTRUNCATEで消せない_合計と明細の食い違いを防ぐ() {
            // 行単位の遅延トリガは TRUNCATE では動かないので、TRUNCATE そのものを拒否する。
            assertRejected(INSUFFICIENT_PRIVILEGE, () -> jdbc.execute("TRUNCATE reservation_item"));
        }

        @Test
        void 町名と地区が食い違う申込を拒否する() {
            // 朝日町（東）なのに地区を西にする
            assertRejected(FOREIGN_KEY_VIOLATION, () -> jdbc.update(
                    "UPDATE reservation SET district_id = 2, collection_date = DATE '2027-05-06' WHERE id = ?",
                    DbFixtures.reservation(jdbc, 1)));
        }

        @Test
        void 地区の収集日でない日の申込を拒否する() {
            // 2027-05-06（木）は西の収集日で、東の収集日ではない
            assertRejected(FOREIGN_KEY_VIOLATION, () -> jdbc.update(
                    "UPDATE reservation SET collection_date = DATE '2027-05-06' WHERE id = ?", DbFixtures.reservation(jdbc, 1)));
        }

        @Test
        void 枠は申込30件までで31件目を拒否する() {
            for (int i = 0; i < 30; i++) {
                DbFixtures.reservation(jdbc, 1);
            }
            assertThat(slotUsage()).isEqualTo("30/30");
            assertRejected(CHECK_VIOLATION, () -> DbFixtures.reservation(jdbc, 1));
        }

        @Test
        void 枠は合計60個までで61個目を拒否する() {
            for (int i = 0; i < 6; i++) {
                DbFixtures.reservation(jdbc, 10);
            }
            assertThat(slotUsage()).isEqualTo("6/60");
            assertRejected(CHECK_VIOLATION, () -> DbFixtures.reservation(jdbc, 1));
        }

        @Test
        void 取り消した分と減らした分はすぐ枠に戻る() {
            long r = DbFixtures.reservation(jdbc, 10);
            DbFixtures.reservation(jdbc, 5);
            jdbc.update("UPDATE reservation SET status = 'CANCELLED', hold_expires_at = NULL WHERE id = ?", r);
            assertThat(slotUsage()).isEqualTo("1/5");
        }

        @Test
        void 枠の件数を申込と無関係に書き換えることはできない() {
            DbFixtures.reservation(jdbc, 1);
            assertRejected(CHECK_VIOLATION, () -> jdbc.update(
                    "UPDATE collection_slot SET reserved_count = 0 WHERE district_id = 1 AND collection_date = '2027-05-07'"));
        }

        @Test
        void 地区の収集曜日でない日の枠は作れない() {
            // 2027-04-07 は水曜。東（火・金）も西（月・木）も収集しない
            assertRejected(FOREIGN_KEY_VIOLATION, () -> jdbc.update(
                    "INSERT INTO collection_slot (district_id, collection_date) VALUES (1, DATE '2027-04-07')"));
        }

        @Test
        void 送信失敗のメール記録はエラー内容が無ければ拒否する() {
            long r = DbFixtures.reservation(jdbc, 1);
            assertRejected(CHECK_VIOLATION, () -> jdbc.update("""
                    INSERT INTO mail_log (reservation_id, kind, to_address, subject, status, attempted_at, created_at)
                    VALUES (?, 'APPLICATION_RECEIVED', 'taro@example.jp', '件名', 'FAILED', now(), now())
                    """, r));
        }

        @Test
        void 同じ日と地区の日次集計は1行だけ() {
            String sql = """
                    INSERT INTO daily_settlement (settlement_date, district_id, payment_count, payment_yen, refund_count,
                        refund_yen, net_yen, generated_at)
                    VALUES (DATE '2027-05-07', 1, 1, 400, 0, 0, 400, now())
                    """;
            jdbc.update(sql);
            assertRejected(UNIQUE_VIOLATION, () -> jdbc.update(sql));
        }

        @Test
        void 支払待ちでない申込に仮押さえ期限を残せない() {
            assertRejected(CHECK_VIOLATION, () -> jdbc.update(
                    "UPDATE reservation SET status = 'CONFIRMED' WHERE id = ?", DbFixtures.reservation(jdbc, 1)));
        }
    }
}
