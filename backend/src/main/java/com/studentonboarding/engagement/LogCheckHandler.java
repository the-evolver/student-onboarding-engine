package com.studentonboarding.engagement;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.studentonboarding.common.AppClock;
import com.studentonboarding.lifecycle.Stage;
import com.studentonboarding.lifecycle.StudentRow;
import com.studentonboarding.notify.NotificationService;
import com.studentonboarding.notify.NotificationService.IntentRequest;
import com.studentonboarding.notify.Purpose;
import com.studentonboarding.policy.Policy;
import com.studentonboarding.policy.PolicyService;
import com.studentonboarding.scheduler.JobHandler;
import com.studentonboarding.scheduler.JobRepository;
import com.studentonboarding.scheduler.JobRow;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.Map;

/**
 * Missing-log rule: at the check time nudge the student; if still missing after parentDelay, nudge the
 * parent. Actual activity (study_log) is re-checked right before each send.
 */
@Component
public class LogCheckHandler implements JobHandler {
    private final JobRepository jobs;
    private final PolicyService policy;
    private final AppClock clock;
    private final NotificationService notifications;
    private final JdbcClient jdbc;
    private final ObjectMapper json;

    public LogCheckHandler(JobRepository jobs, PolicyService policy, AppClock clock, NotificationService notifications,
                           JdbcClient jdbc, ObjectMapper json) {
        this.jobs = jobs;
        this.policy = policy;
        this.clock = clock;
        this.notifications = notifications;
        this.jdbc = jdbc;
        this.json = json;
    }

    @Override
    public boolean supports(String kind) { return JobRow.LOG_CHECK.equals(kind); }

    @Override
    public void handle(StudentRow s, JobRow j) {
        PolicyService.Versioned pv = policy.current();
        Policy p = pv.policy();
        Instant now = clock.now();
        JsonNode payload;
        try { payload = json.readTree(j.payload()); } catch (Exception e) { throw new IllegalStateException("Bad payload", e); }
        String date = payload.get("date").asText();
        String target = payload.get("target").asText();
        if (s.stage() != Stage.ACTIVE) { jobs.finish(j.id(), "CANCELLED", "Student not active"); return; }
        if (p.engagement() == null || !p.engagement().enabled()) {
            jobs.finish(j.id(), "CANCELLED", "Study-log nudges are disabled in policy v" + pv.version()); return;
        }
        if (s.paused()) { jobs.reschedule(j.id(), j.nominalDueAt(), j.dueAt(), "Held: student paused"); return; }
        boolean logged = jdbc.sql("select count(*) from study_log where student_id = :s and log_date = cast(:d as date)")
                .param("s", s.id()).param("d", date).query(Integer.class).single() > 0;
        if (logged) { jobs.finish(j.id(), "CANCELLED", "Study log already submitted"); return; }
        if (!p.quietHours().isAllowed(now)) {
            jobs.reschedule(j.id(), j.nominalDueAt(), p.quietHours().nextAllowed(now), "Deferred by quiet hours");
            return;
        }
        boolean student = "STUDENT".equals(target);
        notifications.createIntents(new IntentRequest(s, Stage.ACTIVE.name(), student ? Purpose.LOG_NUDGE_STUDENT : Purpose.LOG_NUDGE_PARENT,
                j.logicalKey(), j.id(), Map.of("date", date), false, false, now));
        jobs.finish(j.id(), "DONE", (student ? "Student" : "Parent") + " nudged for missing log " + date);
        if (student) {
            Instant nominal = now.plusSeconds(p.engagement().parentDelayMinutes() * 60L);
            jobs.insert(s.id(), "ACTIVE", JobRow.LOG_CHECK, 1, s.id() + ":LOG:" + date + ":PARENT", now, nominal,
                    p.quietHours().nextAllowed(nominal), pv.version(), "{\"date\":\"" + date + "\",\"target\":\"PARENT\"}");
        }
    }
}
