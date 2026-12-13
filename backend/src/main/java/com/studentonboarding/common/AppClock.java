package com.studentonboarding.common;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;

/**
 * The single source of "now" for ALL business logic (scheduling, token expiry, stage age).
 * Demo mode: a persisted, frozen, monotonic simulated instant that only moves when an admin
 * advances it. Non-demo: the system clock. Values are truncated to microseconds (Postgres precision).
 */
@Component
public class AppClock {
    private final JdbcClient jdbc;
    private final boolean demo;
    private volatile Instant cached;

    public AppClock(JdbcClient jdbc, AppProperties props) {
        this.jdbc = jdbc;
        this.demo = props.demo().enabled();
    }

    public boolean isDemo() { return demo; }

    public Instant now() {
        if (!demo) return Instant.now().truncatedTo(ChronoUnit.MICROS);
        Instant c = cached;
        if (c == null) c = load();
        return c;
    }

    private synchronized Instant load() {
        if (cached != null) return cached;
        Instant fromDb = jdbc.sql("select simulated_instant from demo_clock where id = 1")
                .query((rs, n) -> Db.inst(rs, "simulated_instant")).optional().orElse(null);
        if (fromDb == null) {
            fromDb = Instant.now().truncatedTo(ChronoUnit.MICROS);
            persist(fromDb);
        }
        cached = fromDb;
        return fromDb;
    }

    /** Monotonic: moving backwards is refused (only a full demo reset may rewind). */
    public synchronized Instant advanceTo(Instant target) {
        requireDemo();
        Instant cur = now();
        target = target.truncatedTo(ChronoUnit.MICROS);
        if (target.isBefore(cur)) {
            throw ApiException.conflict("CLOCK_NOT_MONOTONIC", "Demo clock can only move forward");
        }
        persist(target);
        cached = target;
        return target;
    }

    public Instant advanceBy(Duration d) {
        if (d.isNegative()) throw ApiException.badRequest("CLOCK_NOT_MONOTONIC", "Duration must be positive");
        return advanceTo(now().plus(d));
    }

    /** Only used by a full demo data reset. */
    public synchronized void resetTo(Instant instant) {
        requireDemo();
        Instant t = instant.truncatedTo(ChronoUnit.MICROS);
        persist(t);
        cached = t;
    }

    /** Re-read from the database (e.g. after another process changed it). */
    public synchronized void reload() {
        cached = null;
    }

    private void requireDemo() {
        if (!demo) throw new ApiException(HttpStatus.NOT_FOUND, "NOT_FOUND", "Demo clock disabled");
    }

    private void persist(Instant t) {
        jdbc.sql("""
                insert into demo_clock(id, enabled, simulated_instant, updated_at) values (1, true, :t, :u)
                on conflict (id) do update set simulated_instant = excluded.simulated_instant, updated_at = excluded.updated_at
                """).param("t", Db.ts(t)).param("u", Db.ts(Instant.now())).update();
    }
}
