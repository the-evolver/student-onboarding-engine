package com.studentonboarding.demo;

import com.studentonboarding.common.ApiException;
import com.studentonboarding.common.AppClock;
import com.studentonboarding.common.AuditService;
import com.studentonboarding.common.Db;
import com.studentonboarding.policy.PolicyService;
import com.studentonboarding.questionnaire.QuestionVersionService;
import com.studentonboarding.scheduler.Worker;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.Map;

@Service
public class DemoService {
    private static final ZoneId IST = ZoneId.of("Asia/Kolkata");

    private final JdbcClient jdbc;
    private final AppClock clock;
    private final Worker worker;
    private final DemoSeeder seeder;
    private final PolicyService policy;
    private final QuestionVersionService versions;
    private final AuditService audit;

    public DemoService(JdbcClient jdbc, AppClock clock, Worker worker, DemoSeeder seeder, PolicyService policy,
                       QuestionVersionService versions, AuditService audit) {
        this.jdbc = jdbc;
        this.clock = clock;
        this.worker = worker;
        this.seeder = seeder;
        this.policy = policy;
        this.versions = versions;
        this.audit = audit;
    }

    /** Wipes all business data, restores default policy and questions, seeds the synthetic scenario. */
    @Transactional
    public void reset(String actor) {
        if (!clock.isDemo()) throw ApiException.notFound("Not available");
        jdbc.sql("""
                truncate table notification_attempt, notification, scheduled_job, attention_item, audit_log, stage_history,
                    onboarding_token, parent_submission, inbound_event, enrollment, questionnaire_answer, questionnaire_session,
                    question_version, student_session, activity_event, study_log, mock_provider_message, mock_failure_rule,
                    student, parent, cro, policy_version
                restart identity
                """).update();
        // Scenario starts at 17:55 IST today (real date) so the 18:00 invitation / 22:00 quiet-hours story plays out.
        clock.resetTo(LocalDate.now(IST).atTime(17, 55).atZone(IST).toInstant());
        policy.resetToDefaults();
        versions.seedIfEmpty();
        seeder.seed();
        audit.record(actor, "DEMO_RESET", null, null, null);
    }

    public Map<String, Object> advance(Long minutes, String toIstLocal, boolean step, String actor) {
        Instant from = clock.now();
        Instant target;
        if (toIstLocal != null && !toIstLocal.isBlank()) {
            try {
                target = LocalDateTime.parse(toIstLocal).atZone(IST).toInstant();
            } catch (Exception e) {
                throw ApiException.badRequest("MALFORMED_REQUEST", "Use yyyy-MM-ddTHH:mm (IST)");
            }
        } else if (minutes != null && minutes > 0 && minutes <= 60L * 24 * 60) {
            target = from.plusSeconds(minutes * 60);
        } else {
            throw ApiException.badRequest("MALFORMED_REQUEST", "Give minutes (1..86400) or a target time");
        }
        if (target.isBefore(from)) throw ApiException.conflict("CLOCK_NOT_MONOTONIC", "Demo clock can only move forward");
        Worker.RunSummary total = worker.runDue();   // anything already due at the starting instant
        int steps = 0;
        if (step) {
            // Walk through every due instant in order, as if the worker had been running the whole time.
            for (; steps < 500; steps++) {
                Instant next = nextDueBetween(clock.now(), target);
                if (next == null) break;
                clock.advanceTo(next);
                total = total.plus(worker.runDue());
            }
        }
        clock.advanceTo(target);
        total = total.plus(worker.runDue());
        audit.record(actor, "DEMO_CLOCK_ADVANCE", null, null, Map.of("from", from.toString(), "to", target.toString(), "step", step));
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("from", from);
        m.put("now", clock.now());
        m.put("steps", steps);
        m.put("processed", total);
        return m;
    }

    private Instant nextDueBetween(Instant now, Instant target) {
        return jdbc.sql("""
                select min(d) as d from (
                  select j.due_at d from scheduled_job j join student s on s.id = j.student_id
                    where j.status = 'PENDING' and s.paused_at is null
                  union all
                  select n.due_at from notification n join student s on s.id = n.student_id
                    where n.status in ('QUEUED','DEFERRED','RETRYABLE_FAILURE','UNKNOWN') and (s.paused_at is null or n.pause_override)
                ) x where d > :now and d <= :target
                """).param("now", Db.ts(now)).param("target", Db.ts(target)).query((rs, n) -> Db.inst(rs, "d")).optional().orElse(null);
    }

    public Map<String, Object> clockState() {
        Instant now = clock.now();
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("demo", clock.isDemo());
        m.put("now", now);
        m.put("nowIst", now.atZone(IST).toLocalDateTime().toString());
        m.put("istTime", now.atZone(IST).toLocalTime().withNano(0).toString());
        m.put("withinSendWindow", policy.current().policy().quietHours().isAllowed(now));
        m.put("workerEnabled", worker.isEnabled());
        return m;
    }
}
