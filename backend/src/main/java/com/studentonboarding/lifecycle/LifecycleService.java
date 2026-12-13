package com.studentonboarding.lifecycle;

import com.studentonboarding.common.ApiException;
import com.studentonboarding.common.AppClock;
import com.studentonboarding.common.Db;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * The only place that changes student.stage. Callers must already hold the student row lock and run
 * inside a transaction; the caller schedules/cancels jobs in the same transaction.
 */
@Service
public class LifecycleService {
    private static final Map<Stage, Set<Stage>> ALLOWED = Map.of(
            Stage.PROSPECT, Set.of(Stage.WAITING_PARENT_FORM),
            Stage.WAITING_PARENT_FORM, Set.of(Stage.WAITING_FIRST_LOGIN),
            Stage.WAITING_FIRST_LOGIN, Set.of(Stage.QUESTIONNAIRE),
            Stage.QUESTIONNAIRE, Set.of(Stage.ACTIVE),
            Stage.ACTIVE, Set.of());

    private final JdbcClient jdbc;
    private final AppClock clock;

    public LifecycleService(JdbcClient jdbc, AppClock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public Instant transition(UUID studentId, Stage from, Stage to, String reason) {
        if (!ALLOWED.get(from).contains(to)) {
            throw ApiException.conflict("INVALID_TRANSITION", "Cannot move from " + from + " to " + to);
        }
        Instant now = clock.now();
        int updated = jdbc.sql("""
                update student set stage = :to, stage_entered_at = :now, version = version + 1,
                    first_login_at = case when :to = 'QUESTIONNAIRE' then coalesce(first_login_at, :now) else first_login_at end,
                    onboarded_at   = case when :to = 'ACTIVE' then coalesce(onboarded_at, :now) else onboarded_at end
                where id = :id and stage = :from
                """).param("to", to.name()).param("now", Db.ts(now)).param("id", studentId).param("from", from.name()).update();
        if (updated != 1) {
            throw ApiException.conflict("STAGE_CHANGED", "Student is no longer in stage " + from);
        }
        jdbc.sql("""
                insert into stage_history(student_id, previous_stage, new_stage, reason, occurred_at)
                values (:id, :from, :to, :reason, :now)
                """).param("id", studentId).param("from", from.name()).param("to", to.name())
                .param("reason", reason).param("now", Db.ts(now)).update();
        return now;
    }
}
