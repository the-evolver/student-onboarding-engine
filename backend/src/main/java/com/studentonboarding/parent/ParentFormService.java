package com.studentonboarding.parent;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.studentonboarding.common.ApiException;
import com.studentonboarding.common.AppClock;
import com.studentonboarding.common.AttentionService;
import com.studentonboarding.common.Db;
import com.studentonboarding.lifecycle.LifecycleService;
import com.studentonboarding.lifecycle.Stage;
import com.studentonboarding.lifecycle.StudentRepository;
import com.studentonboarding.lifecycle.StudentRow;
import com.studentonboarding.scheduler.SchedulerService;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Public, token-scoped parent form. The token alone identifies the student (server-side binding);
 * no student id is ever accepted from the client.
 */
@Service
public class ParentFormService {
    private static final Pattern TOKEN_SHAPE = Pattern.compile("^[A-Za-z0-9_-]{20,100}$");

    private final TokenService tokens;
    private final StudentRepository students;
    private final LifecycleService lifecycle;
    private final SchedulerService scheduler;
    private final AttentionService attention;
    private final JdbcClient jdbc;
    private final AppClock clock;
    private final ObjectMapper json;

    public ParentFormService(TokenService tokens, StudentRepository students, LifecycleService lifecycle,
                             SchedulerService scheduler, AttentionService attention, JdbcClient jdbc, AppClock clock, ObjectMapper json) {
        this.tokens = tokens;
        this.students = students;
        this.lifecycle = lifecycle;
        this.scheduler = scheduler;
        this.attention = attention;
        this.jdbc = jdbc;
        this.clock = clock;
        this.json = json;
    }

    public Map<String, Object> context(String raw) {
        TokenService.TokenRow t = findValidShape(raw);
        Map<String, Object> m = new LinkedHashMap<>();
        if (t.consumedAt() != null) { m.put("status", "COMPLETED"); return m; }
        checkUsable(t);
        StudentRow s = students.get(t.studentId());
        if (s.stage() != Stage.WAITING_PARENT_FORM) { m.put("status", "COMPLETED"); return m; }
        String parentName = jdbc.sql("select name from parent where id = :id").param("id", s.parentId()).query(String.class).single();
        m.put("status", "OPEN");
        m.put("studentFirstName", s.firstName());
        m.put("parentName", parentName);
        m.put("expiresAt", t.expiresAt());
        return m;
    }

    @Transactional
    public Map<String, Object> submit(String raw, ParentFormRequest req) {
        TokenService.TokenRow t0 = findValidShape(raw);
        StudentRow s = students.lock(t0.studentId());                     // lock order: student, then token
        TokenService.TokenRow t = tokens.lockByRawToken(raw).orElseThrow();
        if (t.consumedAt() != null || s.stage() != Stage.WAITING_PARENT_FORM) {
            return Map.of("status", "ALREADY_COMPLETED", "message", "This form has already been submitted. Thank you!");
        }
        checkUsable(t);
        Instant now = clock.now();
        try {
            jdbc.sql("insert into parent_submission(id, student_id, payload, submitted_at) values (:id, :s, cast(:p as jsonb), :now)")
                    .param("id", UUID.randomUUID()).param("s", s.id()).param("p", json.writeValueAsString(req)).param("now", Db.ts(now)).update();
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
        tokens.consume(t.id());
        jdbc.sql("update student set name = :n, student_phone = :p where id = :id")
                .param("n", req.studentName()).param("p", req.studentPhone().isBlank() ? null : req.studentPhone()).param("id", s.id()).update();
        jdbc.sql("update parent set name = :n, phone = :p, email = :e where id = :id")
                .param("n", req.parentName()).param("p", req.parentPhone()).param("e", req.parentEmail()).param("id", s.parentId()).update();
        lifecycle.transition(s.id(), Stage.WAITING_PARENT_FORM, Stage.WAITING_FIRST_LOGIN, "Parent form submitted");
        scheduler.stopStage(s.id(), Stage.WAITING_PARENT_FORM, "Parent form submitted");
        attention.autoResolve(s.id(), "Auto-resolved: parent form submitted", AttentionService.ESCALATED, AttentionService.STUCK);
        scheduler.startStage(s.id(), Stage.WAITING_FIRST_LOGIN);
        return Map.of("status", "SUBMITTED", "message", "Thank you! We've sent the app download link.");
    }

    private TokenService.TokenRow findValidShape(String raw) {
        if (raw == null || !TOKEN_SHAPE.matcher(raw).matches()) throw ApiException.notFound("This link is not valid");
        return tokens.findByRawToken(raw).orElseThrow(() -> ApiException.notFound("This link is not valid"));
    }

    private void checkUsable(TokenService.TokenRow t) {
        if (t.revokedAt() != null) throw ApiException.gone("LINK_REVOKED", "This link has been replaced by a newer one. Please use the most recent message.");
        if (!t.expiresAt().isAfter(clock.now())) throw ApiException.gone("LINK_EXPIRED", "This link has expired. Please contact your CRO for a new one.");
    }
}
