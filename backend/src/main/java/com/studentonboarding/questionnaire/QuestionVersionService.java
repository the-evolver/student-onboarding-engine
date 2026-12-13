package com.studentonboarding.questionnaire;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.studentonboarding.common.ApiException;
import com.studentonboarding.common.AppClock;
import com.studentonboarding.common.AuditService;
import com.studentonboarding.common.Db;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Draft -> publish workflow. Published versions are immutable; at most one DRAFT and one PUBLISHED exist.
 * Sessions pin the version they started with, so publishing never changes an in-progress questionnaire.
 */
@Service
public class QuestionVersionService {
    public record Version(int id, String status, Definition definition, Instant createdAt, Instant publishedAt, String publishedBy) {}

    private final JdbcClient jdbc;
    private final ObjectMapper json;
    private final AppClock clock;
    private final AuditService audit;

    public QuestionVersionService(JdbcClient jdbc, ObjectMapper json, AppClock clock, AuditService audit) {
        this.jdbc = jdbc;
        this.json = json;
        this.clock = clock;
        this.audit = audit;
    }

    public synchronized void seedIfEmpty() {
        Integer n = jdbc.sql("select count(*) from question_version").query(Integer.class).single();
        if (n > 0) return;
        jdbc.sql("""
                insert into question_version(status, definition, created_at, published_at, published_by)
                values ('PUBLISHED', cast(:d as jsonb), :now, :now, 'system')
                """).param("d", write(Definition.defaults())).param("now", Db.ts(clock.now())).update();
    }

    public Version published() {
        seedIfEmpty();
        return jdbc.sql("select * from question_version where status = 'PUBLISHED'").query((rs, i) -> map(rs)).single();
    }

    public Version get(int id) {
        return jdbc.sql("select * from question_version where id = :id").param("id", id).query((rs, i) -> map(rs))
                .optional().orElseThrow(() -> ApiException.notFound("Unknown question version"));
    }

    public Optional<Version> draft() {
        return jdbc.sql("select * from question_version where status = 'DRAFT'").query((rs, i) -> map(rs)).optional();
    }

    public List<Version> all() {
        return jdbc.sql("select * from question_version order by id desc").query((rs, i) -> map(rs)).list();
    }

    /** Save (create or replace) the draft. Invalid drafts may be saved; only publish is gated. */
    @Transactional
    public Map<String, Object> saveDraft(Definition def, String actor) {
        if (def == null || def.questions() == null) throw ApiException.badRequest("MALFORMED_REQUEST", "Definition with questions is required");
        Optional<Version> d = draft();
        if (d.isPresent()) {
            jdbc.sql("update question_version set definition = cast(:d as jsonb) where id = :id")
                    .param("d", write(def)).param("id", d.get().id()).update();
        } else {
            jdbc.sql("insert into question_version(status, definition, created_at) values ('DRAFT', cast(:d as jsonb), :now)")
                    .param("d", write(def)).param("now", Db.ts(clock.now())).update();
        }
        audit.record(actor, "SAVE_QUESTION_DRAFT", "question_version", null, null);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("draft", draft().orElseThrow());
        m.put("errors", QuestionnaireEngine.validate(def));
        return m;
    }

    @Transactional
    public Version publish(String actor) {
        Version d = draft().orElseThrow(() -> ApiException.conflict("NO_DRAFT", "There is no draft to publish"));
        List<String> errors = QuestionnaireEngine.validate(d.definition());
        if (!errors.isEmpty()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "DRAFT_INVALID", "Draft has " + errors.size() + " validation error(s)") {
                @Override public Object details() { return errors; }
            };
        }
        Instant now = clock.now();
        jdbc.sql("update question_version set status = 'RETIRED' where status = 'PUBLISHED'").update();
        jdbc.sql("update question_version set status = 'PUBLISHED', published_at = :now, published_by = :a where id = :id")
                .param("now", Db.ts(now)).param("a", actor).param("id", d.id()).update();
        audit.record(actor, "PUBLISH_QUESTION_VERSION", "question_version:" + d.id(), null, null);
        return get(d.id());
    }

    @Transactional
    public void discardDraft(String actor) {
        jdbc.sql("delete from question_version where status = 'DRAFT'").update();
        audit.record(actor, "DISCARD_QUESTION_DRAFT", "question_version", null, null);
    }

    private Version map(java.sql.ResultSet rs) throws java.sql.SQLException {
        try {
            return new Version(rs.getInt("id"), rs.getString("status"), json.readValue(rs.getString("definition"), Definition.class),
                    Db.inst(rs, "created_at"), Db.inst(rs, "published_at"), rs.getString("published_by"));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    private String write(Definition d) {
        try { return json.writeValueAsString(d); } catch (JsonProcessingException e) { throw new IllegalStateException(e); }
    }
}
