package jp.kakuu.bulkywaste.db;

import static jp.kakuu.bulkywaste.db.SqlStates.CHECK_VIOLATION;
import static jp.kakuu.bulkywaste.db.SqlStates.assertRejected;

import jp.kakuu.bulkywaste.support.IntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/** 合計と明細の一致は COMMIT のときに確かめる（明細を後から入れる通常の手順を妨げない）。 */
@IntegrationTest
class DeferredTotalsCommitTest {

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    TransactionTemplate tx;

    @Test
    void 明細の無い申込はCOMMITで拒否する() {
        assertRejected(CHECK_VIOLATION, () -> tx.executeWithoutResult(s -> {
            long r = DbFixtures.reservation(jdbc, 1);
            jdbc.update("DELETE FROM reservation_item WHERE reservation_id = ?", r);
        }));
    }
}
