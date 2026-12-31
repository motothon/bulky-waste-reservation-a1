package jp.kakuu.bulkywaste.db;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import jp.kakuu.bulkywaste.support.IntegrationTest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/** 何人が同時に申し込んでも枠（30 件）を超えない（依頼書 4.1）。実 DB に別々の接続から同時に入れる。 */
@IntegrationTest
class SlotConcurrencyTest {

    private static final int THREADS = 45;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    TransactionTemplate tx;

    @AfterEach
    void cleanUp() {
        tx.executeWithoutResult(s -> {
            jdbc.update("DELETE FROM reservation_item WHERE reservation_id IN"
                    + " (SELECT id FROM reservation WHERE collection_date = '2027-05-07')");
            jdbc.update("DELETE FROM reservation WHERE collection_date = '2027-05-07'");
        });
    }

    @Test
    void 同時に45件申し込んでも受け付けるのは30件だけ() throws Exception {
        CyclicBarrier start = new CyclicBarrier(THREADS);
        ExecutorService pool = Executors.newFixedThreadPool(THREADS);
        List<Future<String>> results = new ArrayList<>();
        for (int i = 0; i < THREADS; i++) {
            results.add(pool.submit(() -> {
                start.await();
                try {
                    tx.executeWithoutResult(s -> DbFixtures.reservation(jdbc, 1));
                    return "ok";
                } catch (DataAccessException e) {
                    return e.getMostSpecificCause() instanceof SQLException sql ? sql.getSQLState() : e.toString();
                }
            }));
        }
        List<String> outcomes = new ArrayList<>();
        for (Future<String> f : results) {
            outcomes.add(f.get());
        }
        pool.shutdown();

        assertThat(outcomes).filteredOn("ok"::equals).hasSize(30);
        assertThat(outcomes).filteredOn(o -> !"ok".equals(o)).hasSize(15).allMatch(SqlStates.CHECK_VIOLATION::equals);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM reservation WHERE collection_date = '2027-05-07'", Integer.class))
                .isEqualTo(30);
        assertThat(jdbc.queryForObject(
                "SELECT reserved_count FROM collection_slot WHERE district_id = 1 AND collection_date = '2027-05-07'", Integer.class))
                .isEqualTo(30);
    }
}
