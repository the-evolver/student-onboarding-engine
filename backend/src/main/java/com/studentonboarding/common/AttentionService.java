package com.studentonboarding.common;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

import java.util.Map;
import java.util.UUID;

/**
 * "Needs attention" items. At most one unresolved item per (student, type, relatedKey); resolving keeps
 * the row (history is never deleted).
 */
@Service
public class AttentionService {
    public static final String INVALID_PHONE = "INVALID_PHONE";
    public static final String INVALID_EMAIL = "INVALID_EMAIL";
    public static final String EMAIL_BOUNCED = "EMAIL_BOUNCED";
    public static final String SEND_FAILED = "SEND_FAILED";
    public static final String DELIVERY_UNKNOWN = "DELIVERY_UNKNOWN";
    public static final String ESCALATED = "ESCALATED";
    public static final String STUCK = "STUCK";
    public static final String JOB_FAILED = "JOB_FAILED";

    private final JdbcClient jdbc;
    private final AppClock clock;
    private final ObjectMapper json;

    public AttentionService(JdbcClient jdbc, AppClock clock, ObjectMapper json) {
        this.jdbc = jdbc;
        this.clock = clock;
        this.json = json;
    }

    /** @return true if a new item was opened, false if an unresolved one already existed. */
    public boolean open(UUID studentId, String type, String relatedKey, Map<String, ?> details) {
        try {
            return jdbc.sql("""
                    insert into attention_item(id, student_id, type, related_key, details, opened_at)
                    values (:id, :s, :t, :k, cast(:d as jsonb), :now)
                    on conflict (student_id, type, related_key) where resolved_at is null do nothing
                    """).param("id", UUID.randomUUID()).param("s", studentId).param("t", type).param("k", relatedKey)
                    .param("d", json.writeValueAsString(details)).param("now", Db.ts(clock.now())).update() == 1;
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Close open items of the given types automatically (e.g. the stage they were about has completed). */
    public void autoResolve(UUID studentId, String reason, String... types) {
        jdbc.sql("""
                update attention_item set resolved_at = :now, resolved_by = 'system', resolution = :r
                where student_id = :s and resolved_at is null and type in (:types)
                """).param("now", Db.ts(clock.now())).param("r", reason).param("s", studentId)
                .param("types", java.util.List.of(types)).update();
    }
}
