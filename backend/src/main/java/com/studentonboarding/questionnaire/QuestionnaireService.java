package com.studentonboarding.questionnaire;

import com.studentonboarding.common.ApiException;
import com.studentonboarding.common.AppClock;
import com.studentonboarding.common.Db;
import com.studentonboarding.lifecycle.LifecycleService;
import com.studentonboarding.lifecycle.Stage;
import com.studentonboarding.lifecycle.StudentRepository;
import com.studentonboarding.lifecycle.StudentRow;
import com.studentonboarding.questionnaire.Definition.QuestionDef;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Student questionnaire sessions. Answers are immutable in v1. The server decides the next question;
 * answers to ineligible or out-of-order questions are rejected. Completing the last eligible question
 * completes the session and activates the student in the same transaction.
 */
@Service
public class QuestionnaireService {
    private record Session(UUID id, int versionId, String status) {}

    private final JdbcClient jdbc;
    private final AppClock clock;
    private final QuestionVersionService versions;
    private final StudentRepository students;
    private final LifecycleService lifecycle;

    public QuestionnaireService(JdbcClient jdbc, AppClock clock, QuestionVersionService versions,
                                StudentRepository students, LifecycleService lifecycle) {
        this.jdbc = jdbc;
        this.clock = clock;
        this.versions = versions;
        this.students = students;
        this.lifecycle = lifecycle;
    }

    /** Create (or reuse) the session pinned to the currently published version. Caller holds the student lock. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void startSession(UUID studentId) {
        int versionId = versions.published().id();
        jdbc.sql("""
                insert into questionnaire_session(id, student_id, version_id, status, started_at)
                values (:id, :s, :v, 'IN_PROGRESS', :now) on conflict (student_id) do nothing
                """).param("id", UUID.randomUUID()).param("s", studentId).param("v", versionId).param("now", Db.ts(clock.now())).update();
        completeIfDone(studentId);
    }

    public Map<String, Object> state(UUID studentId) {
        Session s = session(studentId).orElseThrow(() -> ApiException.conflict("NO_QUESTIONNAIRE", "Questionnaire starts after your first app login"));
        Definition def = versions.get(s.versionId()).definition();
        Map<String, String> answers = answers(s.id());
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("status", s.status());
        m.put("versionId", s.versionId());
        QuestionnaireEngine.next(def, answers).ifPresentOrElse(q -> m.put("nextQuestion", questionView(q)), () -> m.put("nextQuestion", null));
        List<Map<String, Object>> answered = new ArrayList<>();
        for (QuestionDef q : def.ordered()) {
            if (answers.containsKey(q.id())) answered.add(Map.of("id", q.id(), "text", q.text(), "value", answers.get(q.id())));
        }
        m.put("answered", answered);
        m.put("content", QuestionnaireEngine.visibleContent(def, answers));
        return m;
    }

    @Transactional
    public Map<String, Object> answer(UUID studentId, String questionId, String rawValue) {
        StudentRow st = students.lock(studentId);
        Session s = session(studentId).orElseThrow(() -> ApiException.conflict("NO_QUESTIONNAIRE", "Questionnaire starts after your first app login"));
        Definition def = versions.get(s.versionId()).definition();
        Map<String, String> answers = answers(s.id());
        QuestionDef q = def.question(questionId).orElseThrow(() -> ApiException.badRequest("UNKNOWN_QUESTION", "Unknown question " + questionId));

        if (answers.containsKey(questionId)) {
            String normalized = safeNormalize(q, rawValue);
            if (answers.get(questionId).equals(normalized)) return state(studentId);   // idempotent repeat
            throw ApiException.conflict("ANSWER_IMMUTABLE", "Question " + questionId + " was already answered; answers cannot be changed in v1");
        }
        if (st.stage() != Stage.QUESTIONNAIRE || "COMPLETED".equals(s.status())) {
            throw ApiException.conflict("QUESTIONNAIRE_COMPLETE", "Questionnaire is already complete");
        }
        if (!QuestionnaireEngine.eligible(q.when(), answers)) {
            throw ApiException.conflict("QUESTION_NOT_ELIGIBLE", "Question " + questionId + " does not apply based on your earlier answers");
        }
        QuestionDef next = QuestionnaireEngine.next(def, answers).orElseThrow();
        if (!next.id().equals(questionId)) {
            throw ApiException.conflict("OUT_OF_ORDER", "Please answer " + next.id() + " first");
        }
        String value;
        try {
            value = QuestionnaireEngine.normalizeAnswer(q, rawValue);
        } catch (IllegalArgumentException e) {
            throw ApiException.badRequest("INVALID_ANSWER", e.getMessage());
        }
        jdbc.sql("insert into questionnaire_answer(session_id, question_id, value, answered_at) values (:s, :q, :v, :now)")
                .param("s", s.id()).param("q", questionId).param("v", value).param("now", Db.ts(clock.now())).update();
        completeIfDone(studentId);
        return state(studentId);
    }

    private void completeIfDone(UUID studentId) {
        Session s = session(studentId).orElseThrow();
        if (!"IN_PROGRESS".equals(s.status())) return;
        Definition def = versions.get(s.versionId()).definition();
        if (QuestionnaireEngine.next(def, answers(s.id())).isPresent()) return;
        jdbc.sql("update questionnaire_session set status = 'COMPLETED', completed_at = :now where id = :id")
                .param("now", Db.ts(clock.now())).param("id", s.id()).update();
        lifecycle.transition(studentId, Stage.QUESTIONNAIRE, Stage.ACTIVE, "Questionnaire completed");
    }

    private static String safeNormalize(QuestionDef q, String raw) {
        try { return QuestionnaireEngine.normalizeAnswer(q, raw); } catch (IllegalArgumentException e) { return raw; }
    }

    private static Map<String, Object> questionView(QuestionDef q) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", q.id());
        m.put("text", q.text());
        m.put("type", q.type());
        m.put("choices", q.choices());
        m.put("min", q.min());
        m.put("max", q.max());
        return m;
    }

    private Optional<Session> session(UUID studentId) {
        return jdbc.sql("select id, version_id, status from questionnaire_session where student_id = :s").param("s", studentId)
                .query((rs, n) -> new Session(rs.getObject("id", UUID.class), rs.getInt("version_id"), rs.getString("status"))).optional();
    }

    public Map<String, String> answers(UUID sessionId) {
        Map<String, String> m = new LinkedHashMap<>();
        jdbc.sql("select question_id, value from questionnaire_answer where session_id = :s order by id").param("s", sessionId)
                .query(rs -> { m.put(rs.getString("question_id"), rs.getString("value")); });
        return m;
    }
}
