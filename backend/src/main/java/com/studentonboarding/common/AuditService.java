package com.studentonboarding.common;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

import java.util.Map;

@Service
public class AuditService {
    private final JdbcClient jdbc;
    private final AppClock clock;
    private final ObjectMapper json;

    public AuditService(JdbcClient jdbc, AppClock clock, ObjectMapper json) {
        this.jdbc = jdbc;
        this.clock = clock;
        this.json = json;
    }

    public void record(String actor, String action, String target, String reason, Map<String, ?> details) {
        try {
            jdbc.sql("""
                    insert into audit_log(actor, action, target, reason, details, occurred_at)
                    values (:a, :ac, :t, :r, cast(:d as jsonb), :o)
                    """)
                    .param("a", actor).param("ac", action).param("t", target).param("r", reason)
                    .param("d", details == null ? null : json.writeValueAsString(details))
                    .param("o", Db.ts(clock.now())).update();
        } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }
}
