package jp.kakuu.bulkywaste.db;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import jp.kakuu.bulkywaste.support.IntegrationTest;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationInfo;
import org.flywaydb.core.api.MigrationState;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

@IntegrationTest
class MigrationTest {

    @Autowired
    Flyway flyway;

    @Autowired
    JdbcTemplate jdbc;

    @Test
    void 空のDBに全マイグレーションが成功し_2回目の実行は何もせず形も変わらない() {
        // 1 回目はアプリ起動時に空のコンテナへ実行済み
        List<MigrationInfo> applied = List.of(flyway.info().applied());
        assertThat(applied).isNotEmpty().allMatch(m -> m.getState() == MigrationState.SUCCESS);
        assertThat(flyway.info().pending()).isEmpty();

        List<String> before = schemaSnapshot();
        var second = flyway.migrate();
        assertThat(second.migrationsExecuted).isZero();
        assertThat(schemaSnapshot()).isEqualTo(before);
        flyway.validate();
    }

    private List<String> schemaSnapshot() {
        return jdbc.queryForList("""
                SELECT table_name || '.' || column_name || ':' || data_type || ':' || is_nullable
                  FROM information_schema.columns WHERE table_schema = 'public'
                UNION ALL
                SELECT conrelid::regclass || '.' || conname || ':' || pg_get_constraintdef(oid)
                  FROM pg_constraint WHERE connamespace = 'public'::regnamespace
                UNION ALL
                SELECT indexname || ':' || indexdef FROM pg_indexes WHERE schemaname = 'public'
                ORDER BY 1
                """, String.class);
    }
}
