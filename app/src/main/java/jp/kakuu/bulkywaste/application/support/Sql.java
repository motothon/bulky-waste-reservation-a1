package jp.kakuu.bulkywaste.application.support;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import org.springframework.dao.DataAccessException;

/** JDBC との受け渡し。日時は timestamptz と OffsetDateTime（UTC）でやり取りし、JVM の既定タイムゾーンに頼らない。 */
public final class Sql {

    private Sql() {
    }

    public static OffsetDateTime ts(Instant instant) {
        return instant == null ? null : OffsetDateTime.ofInstant(instant, ZoneOffset.UTC);
    }

    public static Instant instant(ResultSet rs, String column) throws SQLException {
        OffsetDateTime value = rs.getObject(column, OffsetDateTime.class);
        return value == null ? null : value.toInstant();
    }

    /** DB の制約違反のうち、名前で見分けたいもの（枠・返金の上限）に当たったか。 */
    public static boolean violated(DataAccessException e, String constraintName) {
        Throwable cause = e.getMostSpecificCause();
        return cause.getMessage() != null && cause.getMessage().contains("\"" + constraintName + "\"");
    }
}
