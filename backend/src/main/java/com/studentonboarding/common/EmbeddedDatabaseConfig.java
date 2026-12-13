package com.studentonboarding.common;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import javax.sql.DataSource;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Starts a real PostgreSQL server (zonky embedded binaries) when app.embedded-db.enabled=true.
 * The server is held per JVM (not per Spring context) so tests can restart the application
 * against the same database, exactly like a process restart against an external Postgres.
 */
@Configuration
@ConditionalOnProperty(name = "app.embedded-db.enabled", havingValue = "true")
public class EmbeddedDatabaseConfig {

    private static EmbeddedPostgres server;

    static synchronized EmbeddedPostgres server(AppProperties.EmbeddedDb cfg) {
        if (server == null) {
            try {
                Path dir = Path.of(cfg.dataDir()).toAbsolutePath();
                Files.createDirectories(dir.getParent());
                EmbeddedPostgres.Builder b = EmbeddedPostgres.builder()
                        .setDataDirectory(dir)
                        .setCleanDataDirectory(cfg.clean())
                        .setServerConfig("timezone", "UTC");
                if (cfg.port() > 0) b.setPort(cfg.port());   // 0 = pick a free port (tests)
                server = b.start();
                EmbeddedPostgres s = server;
                Runtime.getRuntime().addShutdownHook(new Thread(() -> {
                    try { s.close(); } catch (IOException ignored) { }
                }));
            } catch (IOException e) {
                throw new UncheckedIOException("Could not start embedded PostgreSQL", e);
            }
        }
        return server;
    }

    @Bean
    public DataSource dataSource(AppProperties props) {
        EmbeddedPostgres pg = server(props.embeddedDb());
        HikariConfig hc = new HikariConfig();
        hc.setJdbcUrl(pg.getJdbcUrl("postgres", "postgres"));
        hc.setUsername("postgres");
        hc.setMaximumPoolSize(10);
        return new HikariDataSource(hc);
    }
}
