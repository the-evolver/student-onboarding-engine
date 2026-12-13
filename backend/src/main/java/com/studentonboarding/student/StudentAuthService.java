package com.studentonboarding.student;

import com.studentonboarding.common.ApiException;
import com.studentonboarding.common.AppClock;
import com.studentonboarding.common.AttentionService;
import com.studentonboarding.common.Db;
import com.studentonboarding.common.Hashing;
import com.studentonboarding.lifecycle.LifecycleService;
import com.studentonboarding.lifecycle.Stage;
import com.studentonboarding.lifecycle.StudentRepository;
import com.studentonboarding.lifecycle.StudentRow;
import com.studentonboarding.questionnaire.QuestionnaireService;
import com.studentonboarding.scheduler.SchedulerService;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Student app authentication. A successful credential login from the app is the v1 proof of
 * installation + first login (an APK link click is NOT). The first one moves WAITING_FIRST_LOGIN ->
 * QUESTIONNAIRE exactly once, stops APK reminders and starts the questionnaire session, atomically.
 */
@Service
public class StudentAuthService {
    private static final Duration SESSION_TTL = Duration.ofDays(30);

    private final JdbcClient jdbc;
    private final AppClock clock;
    private final PasswordEncoder encoder;
    private final StudentRepository students;
    private final LifecycleService lifecycle;
    private final SchedulerService scheduler;
    private final QuestionnaireService questionnaire;
    private final AttentionService attention;

    public StudentAuthService(JdbcClient jdbc, AppClock clock, PasswordEncoder encoder, StudentRepository students,
                              LifecycleService lifecycle, SchedulerService scheduler, QuestionnaireService questionnaire,
                              AttentionService attention) {
        this.jdbc = jdbc;
        this.clock = clock;
        this.encoder = encoder;
        this.students = students;
        this.lifecycle = lifecycle;
        this.scheduler = scheduler;
        this.questionnaire = questionnaire;
        this.attention = attention;
    }

    @Transactional
    public Map<String, Object> login(String loginId, String password) {
        if (loginId == null || password == null) throw ApiException.badRequest("MALFORMED_REQUEST", "loginId and password are required");
        Optional<Object[]> cred = jdbc.sql("select id, password_hash from student where login_id = :l").param("l", loginId.trim().toLowerCase())
                .query((rs, n) -> new Object[]{rs.getObject("id", UUID.class), rs.getString("password_hash")}).optional();
        if (cred.isEmpty() || !encoder.matches(password, (String) cred.get()[1])) throw ApiException.unauthorized("Invalid login or password");
        UUID id = (UUID) cred.get()[0];
        StudentRow s = students.lock(id);
        if (s.stage() == Stage.PROSPECT || s.stage() == Stage.WAITING_PARENT_FORM) {
            throw ApiException.conflict("ONBOARDING_NOT_READY", "Your parent needs to complete the onboarding form before you can log in");
        }
        boolean first = false;
        if (s.stage() == Stage.WAITING_FIRST_LOGIN) {
            lifecycle.transition(id, Stage.WAITING_FIRST_LOGIN, Stage.QUESTIONNAIRE, "Verified first login from student app");
            scheduler.stopStage(id, Stage.WAITING_FIRST_LOGIN, "First login verified");
            attention.autoResolve(id, "Auto-resolved: student logged in", AttentionService.ESCALATED, AttentionService.STUCK);
            questionnaire.startSession(id);
            first = true;
        }
        String token = Hashing.randomToken(32);
        jdbc.sql("insert into student_session(token_hash, student_id, created_at, expires_at) values (:h, :s, :now, :exp)")
                .param("h", Hashing.sha256Hex(token)).param("s", id).param("now", Db.ts(clock.now()))
                .param("exp", Db.ts(clock.now().plus(SESSION_TTL))).update();
        StudentRow after = students.get(id);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("token", token);
        m.put("firstLogin", first);
        m.put("firstName", after.firstName());
        m.put("stage", after.stage());
        return m;
    }

    public Optional<UUID> authenticate(String bearer) {
        if (bearer == null || bearer.length() > 200) return Optional.empty();
        return jdbc.sql("select student_id from student_session where token_hash = :h and expires_at > :now")
                .param("h", Hashing.sha256Hex(bearer)).param("now", Db.ts(clock.now())).query(UUID.class).optional();
    }
}
