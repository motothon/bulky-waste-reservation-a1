package jp.kakuu.bulkywaste.application.audit;

import java.time.Instant;
import java.util.Map;
import jp.kakuu.bulkywaste.application.support.Actor;
import jp.kakuu.bulkywaste.application.support.Sql;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/** だれが・いつ・何をしたかを audit_log に追記する（6 章）。書き換えと削除は DB が拒否する。 */
@Component
public class AuditTrail {

    public enum Target { RESERVATION, PAYMENT, REFUND, COLLECTION_RESULT, SETTLEMENT }

    private final JdbcClient jdbc;
    private final JsonMapper json;

    public AuditTrail(JdbcClient jdbc, JsonMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    public void record(Actor actor, String action, Target target, Object targetId, Instant at, Map<String, ?> detail) {
        jdbc.sql("""
                INSERT INTO audit_log (occurred_at, actor_type, actor_user_id, action, target_type, target_id, detail)
                VALUES (:at, :type, :user, :action, :target, :id, CAST(:detail AS jsonb))
                """)
                .param("at", Sql.ts(at))
                .param("type", actor.type().name())
                .param("user", actor.userId())
                .param("action", action)
                .param("target", target.name())
                .param("id", String.valueOf(targetId))
                .param("detail", json.writeValueAsString(detail))
                .update();
    }
}
