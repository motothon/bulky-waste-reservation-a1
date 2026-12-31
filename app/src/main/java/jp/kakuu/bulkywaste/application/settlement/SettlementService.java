package jp.kakuu.bulkywaste.application.settlement;

import java.io.IOException;
import java.io.StringWriter;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import jp.kakuu.bulkywaste.application.audit.AuditTrail;
import jp.kakuu.bulkywaste.application.audit.AuditTrail.Target;
import jp.kakuu.bulkywaste.application.support.Actor;
import jp.kakuu.bulkywaste.application.support.NotFoundException;
import jp.kakuu.bulkywaste.application.support.Sql;
import jp.kakuu.bulkywaste.domain.calendar.BusinessTime;
import jp.kakuu.bulkywaste.domain.calendar.SettlementPeriod;
import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVPrinter;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 夜の集計（5.2・別紙3）。毎日 1 時を過ぎたら、まだ作っていない日（動かなかった日を含む）を前の日まで作る。
 * 入金は市が支払済みを確かめた時刻、返金は市が返金済みを確かめた時刻（verified_at）の日付に入れ、件数は取引の数で数える（Q-5・Q-8）。
 * 1 日・1 地区は 1 行（主キー）で、作り直しは置き換えなので二重にならない。入金も返金も無い地区も 0 の行を出す。
 */
@Service
public class SettlementService {

    /** 入金が起こり得る最初の日（受付開始 2027-04-01）。 */
    public static final LocalDate FIRST_DATE = LocalDate.of(2027, 4, 1);

    /** 毎日この時刻を過ぎたら前の日の分を作る。 */
    public static final LocalTime RUN_AT = LocalTime.of(1, 0);

    public record Row(LocalDate date, String district, int paymentCount, int paymentYen, int refundCount, int refundYen,
            int netYen) {
    }

    private final JdbcClient jdbc;
    private final AuditTrail audit;
    private final Clock clock;

    public SettlementService(JdbcClient jdbc, AuditTrail audit, Clock clock) {
        this.jdbc = jdbc;
        this.audit = audit;
        this.clock = clock;
    }

    /** 作るべき最後の日。1 時より前は前々日まで。 */
    public static LocalDate lastDueDate(Instant now) {
        ZonedDateTime local = now.atZone(BusinessTime.ZONE);
        LocalDate yesterday = local.toLocalDate().minusDays(1);
        return local.toLocalTime().isBefore(RUN_AT) ? yesterday.minusDays(1) : yesterday;
    }

    /** まだ作っていない日をすべて作る。作った日を返す。 */
    @Transactional
    public List<LocalDate> runDue() {
        Instant now = clock.instant();
        LocalDate last = lastDueDate(now);
        Set<LocalDate> done = new HashSet<>(
                jdbc.sql("SELECT DISTINCT settlement_date FROM daily_settlement").query(LocalDate.class).list());
        List<LocalDate> made = new ArrayList<>();
        for (LocalDate d = FIRST_DATE; !d.isAfter(last); d = d.plusDays(1)) {
            if (!done.contains(d)) {
                generate(d, now);
                made.add(d);
            }
        }
        return made;
    }

    /** 1 日分を作る（作り直しても同じ値に置き換わる）。 */
    @Transactional
    public void generate(LocalDate date, Instant now) {
        SettlementPeriod period = SettlementPeriod.of(date);
        int rows = jdbc.sql("""
                INSERT INTO daily_settlement (settlement_date, district_id, payment_count, payment_yen, refund_count, refund_yen,
                    net_yen, generated_at)
                SELECT :date, d.id, coalesce(p.cnt, 0), coalesce(p.yen, 0), coalesce(f.cnt, 0), coalesce(f.yen, 0),
                       coalesce(p.yen, 0) - coalesce(f.yen, 0), :now
                  FROM district d
                  LEFT JOIN (SELECT r.district_id, count(*) AS cnt, sum(pay.amount_yen) AS yen
                               FROM payment pay JOIN reservation r ON r.id = pay.reservation_id
                              WHERE pay.status = 'SUCCEEDED' AND pay.verified_at >= :start AND pay.verified_at < :end
                              GROUP BY r.district_id) p ON p.district_id = d.id
                  LEFT JOIN (SELECT r.district_id, count(*) AS cnt, sum(ref.amount_yen) AS yen
                               FROM refund ref JOIN payment pay ON pay.id = ref.payment_id
                               JOIN reservation r ON r.id = pay.reservation_id
                              WHERE ref.status = 'SUCCEEDED' AND ref.verified_at >= :start AND ref.verified_at < :end
                              GROUP BY r.district_id) f ON f.district_id = d.id
                ON CONFLICT (settlement_date, district_id) DO UPDATE SET
                    payment_count = EXCLUDED.payment_count, payment_yen = EXCLUDED.payment_yen,
                    refund_count = EXCLUDED.refund_count, refund_yen = EXCLUDED.refund_yen,
                    net_yen = EXCLUDED.net_yen, generated_at = EXCLUDED.generated_at
                """)
                .param("date", date)
                .param("now", Sql.ts(now))
                .param("start", Sql.ts(period.startInclusive()))
                .param("end", Sql.ts(period.endExclusive()))
                .update();
        audit.record(Actor.system(), "SETTLEMENT_GENERATED", Target.SETTLEMENT, date, now, Map.of("rows", rows));
    }

    public List<LocalDate> generatedDates() {
        return jdbc.sql("SELECT DISTINCT settlement_date FROM daily_settlement ORDER BY settlement_date DESC")
                .query(LocalDate.class).list();
    }

    public List<Row> rows(LocalDate date) {
        return jdbc.sql("""
                SELECT s.settlement_date, d.name, s.payment_count, s.payment_yen, s.refund_count, s.refund_yen, s.net_yen
                  FROM daily_settlement s JOIN district d ON d.id = s.district_id
                 WHERE s.settlement_date = ? ORDER BY d.id
                """).param(date)
                .query((rs, n) -> new Row(rs.getObject(1, LocalDate.class), rs.getString(2), rs.getInt(3), rs.getInt(4), rs.getInt(5),
                        rs.getInt(6), rs.getInt(7)))
                .list();
    }

    /** 会計課へ渡す CSV（別紙3: UTF-8、1 行目は見出し）。BOM なし・改行 LF（PR #1 の要判断どおりの暫定）。 */
    public byte[] csv(LocalDate date) {
        List<Row> rows = rows(date);
        if (rows.isEmpty()) {
            throw new NotFoundException("settlement");
        }
        StringWriter out = new StringWriter();
        CSVFormat format = CSVFormat.DEFAULT.builder().setRecordSeparator("\n")
                .setHeader("日付", "地区", "入金件数", "入金額", "返金件数", "返金額", "差引額").get();
        try (CSVPrinter printer = new CSVPrinter(out, format)) {
            for (Row r : rows) {
                printer.printRecord(r.date(), r.district(), r.paymentCount(), r.paymentYen(), r.refundCount(), r.refundYen(),
                        r.netYen());
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return out.toString().getBytes(StandardCharsets.UTF_8);
    }
}
