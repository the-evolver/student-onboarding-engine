package com.studentonboarding.common;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import javax.sql.DataSource;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;

/**
 * Accepts the standard {@code DATABASE_URL=postgresql://user:pass@host[:port]/db?sslmode=require} that hosted
 * Postgres providers (Neon, Render, Supabase…) hand out, so deployment is a single paste. Only active when the
 * embedded database is off and DATABASE_URL is set; SPRING_DATASOURCE_* keeps working otherwise.
 */
@Configuration
@ConditionalOnExpression("'${app.embedded-db.enabled:true}' == 'false' && '${DATABASE_URL:}' != ''")
public class ExternalDatabaseConfig {

    public record Jdbc(String url, String username, String password) {}

    static Jdbc parse(String databaseUrl) {
        URI u = URI.create(databaseUrl.trim().replaceFirst("^postgres(ql)?://", "http://"));
        if (u.getHost() == null || u.getPath() == null || u.getPath().length() < 2)
            throw new IllegalStateException("DATABASE_URL must look like postgresql://user:password@host/database");
        String user = null, pass = null;
        if (u.getRawUserInfo() != null) {
            String[] up = u.getRawUserInfo().split(":", 2);
            user = percentDecode(up[0]);
            if (up.length > 1) pass = percentDecode(up[1]);
        }
        String query = u.getRawQuery() == null ? "sslmode=require" : u.getRawQuery();
        // libpq-only parameters that the JDBC driver rejects or ignores noisily.
        query = query.replaceAll("(^|&)channel_binding=[^&]*", "").replaceAll("^&", "");
        String url = "jdbc:postgresql://" + u.getHost() + (u.getPort() > 0 ? ":" + u.getPort() : "") + u.getRawPath()
                + (query.isEmpty() ? "" : "?" + query);
        return new Jdbc(url, user, pass);
    }

    /** URI userinfo decoding: only %XX escapes are decoded; '+' is a literal plus, not a space. */
    private static String percentDecode(String s) {
        return URLDecoder.decode(s.replace("+", "%2B"), StandardCharsets.UTF_8);
    }

    @Bean
    public DataSource dataSource(org.springframework.core.env.Environment env) {
        Jdbc j = parse(env.getRequiredProperty("DATABASE_URL"));
        HikariConfig hc = new HikariConfig();
        hc.setJdbcUrl(j.url());
        hc.setUsername(j.username());
        hc.setPassword(j.password());
        hc.setMaximumPoolSize(5);          // small free-tier databases
        hc.setMinimumIdle(1);
        hc.setConnectionTimeout(20_000);   // serverless Postgres may need a moment to wake up
        return new HikariDataSource(hc);
    }
}
