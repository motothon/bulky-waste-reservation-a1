package jp.kakuu.bulkywaste.db;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.SQLException;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;

/** DB が拒否したことを、SQLSTATE（呼び出し側が分岐に使う種別）で確かめる。 */
final class SqlStates {

    static final String UNIQUE_VIOLATION = "23505";
    static final String FOREIGN_KEY_VIOLATION = "23503";
    static final String CHECK_VIOLATION = "23514";
    static final String NOT_NULL_VIOLATION = "23502";
    static final String INSUFFICIENT_PRIVILEGE = "42501";

    private SqlStates() {
    }

    static void assertRejected(String sqlState, ThrowingCallable statement) {
        assertThatThrownBy(statement)
                .satisfies(e -> {
                    Throwable t = e;
                    while (t != null && !(t instanceof SQLException)) {
                        t = t.getCause();
                    }
                    org.assertj.core.api.Assertions.assertThat(t).as("SQLException の原因").isNotNull();
                    org.assertj.core.api.Assertions.assertThat(((SQLException) t).getSQLState()).isEqualTo(sqlState);
                });
    }
}
