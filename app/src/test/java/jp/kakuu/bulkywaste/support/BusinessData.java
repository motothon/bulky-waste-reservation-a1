package jp.kakuu.bulkywaste.support;

import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import javax.sql.DataSource;

/**
 * 業務の試験の前後で、申込・支払・返金・通知・メール・監査・集計を空にし、枠の数を 0 に戻す。
 * 業務では消せない表（監査・お金）なので、試験の DB の中だけでトリガを止めて消す（session_replication_role）。
 */
public final class BusinessData {

    private BusinessData() {
    }

    public static void clear(DataSource dataSource) {
        try (Connection c = dataSource.getConnection()) {
            c.setAutoCommit(false);
            try (Statement s = c.createStatement()) {
                s.execute("SET LOCAL session_replication_role = replica");
                s.execute("TRUNCATE refund, payment_event, payment, mail_log, audit_log, reservation_item, reservation,"
                        + " daily_settlement");
                s.execute("UPDATE collection_slot SET reserved_count = 0, reserved_items = 0"
                        + " WHERE reserved_count <> 0 OR reserved_items <> 0");
            }
            c.commit();
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }
}
