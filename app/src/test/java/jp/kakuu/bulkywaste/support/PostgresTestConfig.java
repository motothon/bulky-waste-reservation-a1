package jp.kakuu.bulkywaste.support;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** 本番と同じ PostgreSQL 19 を Testcontainers で起動する（H2 ではロックや型の動きが違うため使わない）。 */
@TestConfiguration(proxyBeanMethods = false)
public class PostgresTestConfig {

    public static final String IMAGE = "postgres:19";

    @Bean
    @ServiceConnection
    PostgreSQLContainer postgres() {
        return new PostgreSQLContainer(IMAGE);
    }
}
