import java.math.BigDecimal;
import java.sql.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

/** PR #1 の設計判断のための使い捨て実験。実 DB（PostgreSQL 19）に対して動かす。 */
public class Exp {
    static final String URL = "jdbc:postgresql://localhost:25432/exp";

    static Connection conn() throws SQLException {
        return DriverManager.getConnection(URL, "postgres", "exp");
    }

    public static void main(String[] a) throws Exception {
        switch (a[0]) {
            case "slot" -> slot();
            case "event" -> event();
            case "refund" -> refund();
            case "time" -> time();
            default -> throw new IllegalArgumentException(a[0]);
        }
    }

    // ---------- E1: 同時申込で枠（30件・60個）を超えないか ----------
    static void slot() throws Exception {
        try (Connection c = conn(); Statement s = c.createStatement()) {
            s.execute("DROP TABLE IF EXISTS exp_res; CREATE TABLE exp_res (id serial, d smallint, dt date, items int)");
            s.execute("ALTER TABLE collection_slot DROP CONSTRAINT IF EXISTS slot_count_within_capacity");
            s.execute("ALTER TABLE collection_slot DROP CONSTRAINT IF EXISTS slot_items_within_capacity");
        }
        for (String strategy : List.of("naive", "serializable", "for_update", "conditional_update", "check_only", "trigger_counter")) {
            for (int[] shape : List.of(new int[] {60, 1}, new int[] {60, 3})) {
                runSlot(strategy, shape[0], shape[1]);
            }
        }
    }

    static void runSlot(String strategy, int threads, int itemsEach) throws Exception {
        try (Connection c = conn(); Statement s = c.createStatement()) {
            // 準備は DB のトリガを止めて行う（枠の件数を直接 0 に戻すため）
            s.execute("SET session_replication_role = replica");
            s.execute("DELETE FROM reservation_item; DELETE FROM reservation");
            s.execute("TRUNCATE exp_res");
            s.execute("UPDATE collection_slot SET reserved_count = 0, reserved_items = 0");
            s.execute("ALTER TABLE collection_slot DROP CONSTRAINT IF EXISTS slot_count_within_capacity");
            s.execute("ALTER TABLE collection_slot DROP CONSTRAINT IF EXISTS slot_items_within_capacity");
            if (strategy.equals("check_only") || strategy.equals("trigger_counter")) {
                s.execute("ALTER TABLE collection_slot ADD CONSTRAINT slot_count_within_capacity CHECK (reserved_count BETWEEN 0 AND max_reservations)");
                s.execute("ALTER TABLE collection_slot ADD CONSTRAINT slot_items_within_capacity CHECK (reserved_items BETWEEN 0 AND max_items)");
            }
        }
        CyclicBarrier barrier = new CyclicBarrier(threads);
        AtomicInteger ok = new AtomicInteger(), rejected = new AtomicInteger(), errors = new AtomicInteger(), retries = new AtomicInteger();
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        long t0 = System.nanoTime();
        List<Future<?>> fs = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            fs.add(pool.submit(() -> {
                try (Connection c = conn()) {
                    c.setAutoCommit(false);
                    if (strategy.equals("serializable")) c.setTransactionIsolation(Connection.TRANSACTION_SERIALIZABLE);
                    if (!strategy.equals("trigger_counter")) {
                        // アプリが枠の件数を自分で数える案は、DB の見張りトリガを止めて比べる
                        try (Statement s = c.createStatement()) { s.execute("SET session_replication_role = replica"); }
                        c.commit();
                    }
                    barrier.await();
                    for (int attempt = 0; attempt < 10; attempt++) {
                        try {
                            boolean accepted = book(c, strategy, itemsEach);
                            c.commit();
                            (accepted ? ok : rejected).incrementAndGet();
                            return null;
                        } catch (SQLException e) {
                            c.rollback();
                            if ("40001".equals(e.getSQLState())) { retries.incrementAndGet(); continue; }
                            if ("23514".equals(e.getSQLState())) { rejected.incrementAndGet(); return null; }
                            errors.incrementAndGet();
                            return null;
                        }
                    }
                    errors.incrementAndGet();
                }
                return null;
            }));
        }
        for (Future<?> f : fs) f.get();
        pool.shutdown();
        long ms = (System.nanoTime() - t0) / 1_000_000;
        try (Connection c = conn(); Statement s = c.createStatement();
             ResultSet rs = s.executeQuery(strategy.equals("trigger_counter")
                     ? "SELECT count(*), coalesce(sum(total_items),0) FROM reservation"
                     : "SELECT count(*), coalesce(sum(items),0) FROM exp_res")) {
            rs.next();
            System.out.printf("E1 %-18s threads=%d items=%d -> 受付=%d 拒否=%d 異常=%d 再試行=%d | DB上の件数=%d 個数=%d | %dms%n",
                    strategy, threads, itemsEach, ok.get(), rejected.get(), errors.get(), retries.get(), rs.getInt(1), rs.getInt(2), ms);
        }
    }

    static final AtomicLong SEQ = new AtomicLong();

    static boolean book(Connection c, String strategy, int items) throws Exception {
        String where = " WHERE district_id = 1 AND collection_date = DATE '2027-05-07'";
        switch (strategy) {
            case "trigger_counter" -> {
                // 採用案: 申込の行を入れるだけ。枠の件数は DB のトリガが足し、30 件・60 個の CHECK が止める
                Thread.sleep(5);
                long n = SEQ.incrementAndGet();
                try (PreparedStatement ps = c.prepareStatement("""
                        INSERT INTO reservation (reception_no, access_token_hash, channel, status, town_id, district_id, collection_date,
                          applicant_name, address, phone, email, put_out_place, total_items, total_fee_yen, hold_expires_at, created_at, updated_at)
                        VALUES (?, sha256(?::bytea), 'ONLINE', 'PENDING_PAYMENT', 1, 1, DATE '2027-05-07', 'a', 'b', '090-0000-0000',
                          'a@example.jp', 'c', ?, ?, now(), now(), now()) RETURNING id""")) {
                    ps.setString(1, "R-EXP-" + n);
                    ps.setString(2, "t" + n);
                    ps.setInt(3, items);
                    ps.setInt(4, items * 400);
                    try (ResultSet rs = ps.executeQuery()) {
                        rs.next();
                        try (PreparedStatement pi = c.prepareStatement(
                                "INSERT INTO reservation_item (reservation_id, item_id, quantity, unit_fee_yen) VALUES (?, 1, ?, 400)")) {
                            pi.setLong(1, rs.getLong(1));
                            pi.setInt(2, items);
                            pi.executeUpdate();
                        }
                    }
                }
                return true;
            }
            case "naive", "serializable" -> {
                try (Statement s = c.createStatement();
                     ResultSet rs = s.executeQuery("SELECT count(*), coalesce(sum(items),0) FROM exp_res WHERE d = 1 AND dt = DATE '2027-05-07'")) {
                    rs.next();
                    Thread.sleep(5); // アプリ側の処理時間の代わり
                    if (rs.getInt(1) + 1 > 30 || rs.getInt(2) + items > 60) return false;
                }
            }
            case "for_update" -> {
                try (Statement s = c.createStatement()) {
                    s.executeQuery("SELECT 1 FROM collection_slot" + where + " FOR UPDATE").close();
                    try (ResultSet rs = s.executeQuery("SELECT count(*), coalesce(sum(items),0) FROM exp_res WHERE d = 1 AND dt = DATE '2027-05-07'")) {
                        rs.next();
                        Thread.sleep(5);
                        if (rs.getInt(1) + 1 > 30 || rs.getInt(2) + items > 60) return false;
                    }
                }
            }
            case "conditional_update" -> {
                try (PreparedStatement ps = c.prepareStatement("UPDATE collection_slot SET reserved_count = reserved_count + 1,"
                        + " reserved_items = reserved_items + ?" + where
                        + " AND reserved_count + 1 <= max_reservations AND reserved_items + ? <= max_items")) {
                    ps.setInt(1, items);
                    ps.setInt(2, items);
                    Thread.sleep(5);
                    if (ps.executeUpdate() == 0) return false;
                }
            }
            case "check_only" -> {
                try (PreparedStatement ps = c.prepareStatement("UPDATE collection_slot SET reserved_count = reserved_count + 1,"
                        + " reserved_items = reserved_items + ?" + where)) {
                    ps.setInt(1, items);
                    Thread.sleep(5);
                    ps.executeUpdate();
                }
            }
            default -> throw new IllegalArgumentException(strategy);
        }
        try (PreparedStatement ps = c.prepareStatement("INSERT INTO exp_res (d, dt, items) VALUES (1, DATE '2027-05-07', ?)")) {
            ps.setInt(1, items);
            ps.executeUpdate();
        }
        return true;
    }

    // ---------- E2: 同じ event_id の通知が同時に届いたとき何回処理されるか ----------
    static void event() throws Exception {
        try (Connection c = conn(); Statement s = c.createStatement()) {
            s.execute("DROP TABLE IF EXISTS exp_event_nouniq; CREATE TABLE exp_event_nouniq (event_id text, received_at timestamptz)");
            s.execute("DROP TABLE IF EXISTS exp_processed; CREATE TABLE exp_processed (event_id text)");
            s.execute("SET session_replication_role = replica");
            s.execute("TRUNCATE payment_event");
        }
        for (String strategy : List.of("select_then_insert", "unique_catch", "on_conflict")) {
            int processed = deliverConcurrently(strategy, 20, "evt_" + strategy, false);
            System.out.printf("E2 %-20s 同時20通 -> 業務処理の回数=%d%n", strategy, processed);
        }
        int processed = deliverConcurrently("on_conflict", 2, "evt_rollback", true);
        System.out.printf("E2 %-20s 1通目が途中で失敗(ROLLBACK)+2通目 -> 業務処理の回数=%d（1が正しい: 失敗した方は処理済みにならない）%n", "on_conflict", processed);
    }

    static int deliverConcurrently(String strategy, int n, String eventId, boolean firstRollsBack) throws Exception {
        try (Connection c = conn(); Statement s = c.createStatement()) {
            s.execute("TRUNCATE exp_processed");
        }
        CyclicBarrier barrier = new CyclicBarrier(n);
        ExecutorService pool = Executors.newFixedThreadPool(n);
        List<Future<?>> fs = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            final boolean rollback = firstRollsBack && i == 0;
            fs.add(pool.submit(() -> {
                try (Connection c = conn()) {
                    c.setAutoCommit(false);
                    if (firstRollsBack) {
                        if (!rollback) Thread.sleep(50); // 2通目は1通目の処理中に届く
                    } else {
                        barrier.await();
                    }
                    boolean first;
                    try {
                        first = switch (strategy) {
                            case "select_then_insert" -> {
                                try (PreparedStatement ps = c.prepareStatement("SELECT 1 FROM exp_event_nouniq WHERE event_id = ?")) {
                                    ps.setString(1, eventId);
                                    try (ResultSet rs = ps.executeQuery()) {
                                        if (rs.next()) yield false;
                                    }
                                }
                                Thread.sleep(5);
                                try (PreparedStatement ps = c.prepareStatement("INSERT INTO exp_event_nouniq VALUES (?, now())")) {
                                    ps.setString(1, eventId);
                                    ps.executeUpdate();
                                }
                                yield true;
                            }
                            case "unique_catch" -> {
                                try (PreparedStatement ps = c.prepareStatement(insertEvent(""))) {
                                    ps.setString(1, eventId);
                                    ps.executeUpdate();
                                    yield true;
                                }
                            }
                            default -> {
                                try (PreparedStatement ps = c.prepareStatement(insertEvent(" ON CONFLICT (event_id) DO NOTHING"))) {
                                    ps.setString(1, eventId);
                                    yield ps.executeUpdate() == 1;
                                }
                            }
                        };
                    } catch (SQLException e) {
                        c.rollback();
                        if ("23505".equals(e.getSQLState())) return null;
                        throw e;
                    }
                    if (first) {
                        try (PreparedStatement ps = c.prepareStatement("INSERT INTO exp_processed VALUES (?)")) {
                            ps.setString(1, eventId);
                            ps.executeUpdate();
                        }
                    }
                    if (rollback) {
                        Thread.sleep(200); // 処理の途中で落ちた
                        c.rollback();
                    } else {
                        c.commit();
                    }
                }
                return null;
            }));
        }
        for (Future<?> f : fs) f.get();
        pool.shutdown();
        try (Connection c = conn(); Statement s = c.createStatement();
             ResultSet rs = s.executeQuery("SELECT count(*) FROM exp_processed")) {
            rs.next();
            return rs.getInt(1);
        }
    }

    static String insertEvent(String suffix) {
        return "INSERT INTO payment_event (event_id, event_type, provider_payment_id, order_id, amount_yen, occurred_at, received_at, raw_body)"
                + " VALUES (?, 'payment.succeeded', 'pay', 'R', 400, now(), now(), '{}')" + suffix;
    }

    // ---------- E3: 同時の返金で支払額を超えないか ----------
    static void refund() throws Exception {
        long paymentId;
        try (Connection c = conn(); Statement s = c.createStatement()) {
            c.setAutoCommit(false);
            s.execute("SET session_replication_role = replica");
            s.execute("DELETE FROM refund; DELETE FROM payment; DELETE FROM reservation_item; DELETE FROM reservation");
            s.execute("UPDATE collection_slot SET reserved_count = 0, reserved_items = 0");
            s.execute("SET session_replication_role = origin");
            s.execute("""
                    INSERT INTO reservation (reception_no, access_token_hash, channel, status, town_id, district_id, collection_date,
                      applicant_name, address, phone, email, put_out_place, total_items, total_fee_yen, created_at, updated_at)
                    VALUES ('R-EXP-0001', sha256('x'), 'ONLINE', 'CONFIRMED', 1, 1, DATE '2027-05-07', 'a', 'b', '090-0000-0000',
                      'a@example.jp', 'c', 1, 1200, now(), now())""");
            s.execute("INSERT INTO reservation_item (reservation_id, item_id, quantity, unit_fee_yen) SELECT id, 14, 1, 1200 FROM reservation");
            try (ResultSet rs = s.executeQuery("""
                    INSERT INTO payment (reservation_id, provider_payment_id, order_id, amount_yen, status, is_current,
                      provider_occurred_at, verified_at, created_at)
                    SELECT id, 'pay_exp', 'R', 1000, 'SUCCEEDED', true, now(), now(), now() FROM reservation RETURNING id""")) {
                rs.next();
                paymentId = rs.getLong(1);
            }
            // 比較用: 合計を数えて確かめるトリガ（累計列を使わない案）
            s.execute("""
                    CREATE OR REPLACE FUNCTION exp_sum_check() RETURNS trigger LANGUAGE plpgsql AS $$
                    BEGIN
                      IF (SELECT coalesce(sum(amount_yen),0) FROM refund WHERE payment_id = NEW.payment_id AND status <> 'FAILED')
                         + NEW.amount_yen > (SELECT amount_yen FROM payment WHERE id = NEW.payment_id) THEN
                        RAISE EXCEPTION 'over' USING ERRCODE = 'check_violation';
                      END IF;
                      PERFORM pg_sleep(0.005);
                      RETURN NEW;
                    END $$""");
            c.commit();
        }
        for (String strategy : List.of("sum_trigger", "counter_column_check")) {
            try (Connection c = conn(); Statement s = c.createStatement()) {
                s.execute("SET session_replication_role = replica");
                s.execute("ALTER TABLE refund DISABLE TRIGGER refund_tracks_commitment");
                s.execute("DELETE FROM refund");
                s.execute("UPDATE payment SET refund_committed_yen = 0");
                s.execute("DROP TRIGGER IF EXISTS exp_sum ON refund");
                s.execute("SET session_replication_role = origin");
                if (strategy.equals("sum_trigger")) {
                    s.execute("CREATE TRIGGER exp_sum BEFORE INSERT ON refund FOR EACH ROW EXECUTE FUNCTION exp_sum_check()");
                } else {
                    s.execute("ALTER TABLE refund ENABLE TRIGGER refund_tracks_commitment");
                }
            }
            int n = 10;
            CyclicBarrier barrier = new CyclicBarrier(n);
            AtomicInteger ok = new AtomicInteger(), rejected = new AtomicInteger();
            ExecutorService pool = Executors.newFixedThreadPool(n);
            List<Future<?>> fs = new ArrayList<>();
            final long pid = paymentId;
            for (int i = 0; i < n; i++) {
                fs.add(pool.submit(() -> {
                    try (Connection c = conn()) {
                        c.setAutoCommit(false);
                        barrier.await();
                        try (PreparedStatement ps = c.prepareStatement("INSERT INTO refund (payment_id, request_id, amount_yen, status, reason,"
                                + " requested_at) VALUES (?, gen_random_uuid(), 600, 'REQUESTED', 'CANCELLED', now())")) {
                            ps.setLong(1, pid);
                            ps.executeUpdate();
                            c.commit();
                            ok.incrementAndGet();
                        } catch (SQLException e) {
                            c.rollback();
                            if ("23514".equals(e.getSQLState())) rejected.incrementAndGet();
                            else throw e;
                        }
                    }
                    return null;
                }));
            }
            for (Future<?> f : fs) f.get();
            pool.shutdown();
            try (Connection c = conn(); Statement s = c.createStatement();
                 ResultSet rs = s.executeQuery("SELECT coalesce(sum(amount_yen),0) FROM refund")) {
                rs.next();
                System.out.printf("E3 %-22s 支払1000円に600円の返金を同時10件 -> 受付=%d 拒否=%d | 返金の合計=%d円%n",
                        strategy, ok.get(), rejected.get(), rs.getInt(1));
            }
        }
        try (Connection c = conn(); Statement s = c.createStatement()) {
            s.execute("DROP TRIGGER IF EXISTS exp_sum ON refund");
            s.execute("ALTER TABLE refund ENABLE TRIGGER refund_tracks_commitment");
        }
    }

    // ---------- E4: 日時型と日付境界、金額の型 ----------
    static void time() throws Exception {
        System.out.println("E4 JVM の既定タイムゾーン = " + TimeZone.getDefault().getID());
        try (Connection c = conn(); Statement s = c.createStatement()) {
            s.execute("DROP TABLE IF EXISTS exp_time; CREATE TABLE exp_time (label text, tz timestamptz, ntz timestamp, amt integer)");
            // 日本時間の 5/7 0:00:00 ちょうどと 5/7 23:59:59.999999
            for (String[] row : List.of(new String[] {"0時ちょうど", "2027-05-06T15:00:00Z"}, new String[] {"23時59分59秒台", "2027-05-07T14:59:59.999999Z"})) {
                Instant i = Instant.parse(row[1]);
                try (PreparedStatement ps = c.prepareStatement("INSERT INTO exp_time VALUES (?, ?, ?, NULL)")) {
                    ps.setString(1, row[0]);
                    ps.setObject(2, i.atOffset(ZoneOffset.UTC));                 // timestamptz に OffsetDateTime
                    ps.setTimestamp(3, Timestamp.from(i));                         // timestamp(タイムゾーンなし) に java.sql.Timestamp
                    ps.executeUpdate();
                }
            }
            for (String sessionTz : List.of("UTC", "Asia/Tokyo", "America/New_York")) {
                s.execute("SET TIME ZONE '" + sessionTz + "'");
                try (ResultSet rs = s.executeQuery("SELECT label, tz::date, (tz AT TIME ZONE 'Asia/Tokyo')::date, ntz FROM exp_time ORDER BY tz")) {
                    while (rs.next()) {
                        System.out.printf("E4 session=%-16s %-14s tz::date=%s  (tz AT TIME ZONE 'Asia/Tokyo')::date=%s  timestamp列の値=%s%n",
                                sessionTz, rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4));
                    }
                }
            }
            // 金額の型
            s.execute("INSERT INTO exp_time (label, amt) VALUES ('numeric 400.5', 400.5)");
            try (PreparedStatement ps = c.prepareStatement("INSERT INTO exp_time (label, amt) VALUES ('setBigDecimal 400.5', ?)")) {
                ps.setBigDecimal(1, new BigDecimal("400.5"));
                ps.executeUpdate();
            }
            try {
                s.execute("INSERT INTO exp_time (label, amt) VALUES ('text 400.5', '400.5')");
            } catch (SQLException e) {
                System.out.println("E4 text '400.5' → 拒否 SQLSTATE=" + e.getSQLState());
            }
            try (ResultSet rs = s.executeQuery("SELECT label, amt FROM exp_time WHERE amt IS NOT NULL")) {
                while (rs.next()) System.out.println("E4 金額 " + rs.getString(1) + " → 保存された値=" + rs.getInt(2));
            }
        }
    }
}
