package com.studentonboarding.scheduler;

import com.studentonboarding.common.AppClock;
import com.studentonboarding.common.AttentionService;
import com.studentonboarding.lifecycle.Contacts;
import com.studentonboarding.lifecycle.Stage;
import com.studentonboarding.lifecycle.StudentRepository;
import com.studentonboarding.lifecycle.StudentRow;
import com.studentonboarding.notify.NotificationService;
import com.studentonboarding.notify.NotificationService.IntentRequest;
import com.studentonboarding.notify.Purpose;
import com.studentonboarding.parent.TokenService;
import com.studentonboarding.policy.Policy;
import com.studentonboarding.policy.PolicyService;
import com.studentonboarding.policy.QuietHours;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Invitation/reminder rounds and escalation for the two waiting stages. Everything is re-evaluated at
 * dispatch against the CURRENT state and policy: stage, pause, max rounds, interval and quiet hours.
 * Sending a message never completes a stage.
 */
@Component
public class OnboardingRoundHandler implements JobHandler {
    private final JobRepository jobs;
    private final JobScheduling scheduling;
    private final PolicyService policy;
    private final AppClock clock;
    private final NotificationService notifications;
    private final TokenService tokens;
    private final AttentionService attention;
    private final StudentRepository students;
    private final JdbcClient jdbc;

    public OnboardingRoundHandler(JobRepository jobs, JobScheduling scheduling, PolicyService policy, AppClock clock,
                                  NotificationService notifications, TokenService tokens, AttentionService attention,
                                  StudentRepository students, JdbcClient jdbc) {
        this.jobs = jobs;
        this.scheduling = scheduling;
        this.policy = policy;
        this.clock = clock;
        this.notifications = notifications;
        this.tokens = tokens;
        this.attention = attention;
        this.students = students;
        this.jdbc = jdbc;
    }

    @Override
    public boolean supports(String kind) {
        return JobRow.ROUND.equals(kind) || JobRow.ESCALATION.equals(kind);
    }

    @Override
    public void handle(StudentRow s, JobRow j) {
        Instant now = clock.now();
        Policy p = policy.current().policy();
        QuietHours q = p.quietHours();
        Stage stage = Stage.valueOf(j.stage());

        if (s.stage() != stage) {
            jobs.finish(j.id(), "CANCELLED", "Obsolete: student already moved to " + s.stage());
            return;
        }
        if (s.paused()) {
            jobs.reschedule(j.id(), j.nominalDueAt(), j.dueAt(), "Held: student paused");
            return;
        }

        if (JobRow.ESCALATION.equals(j.kind()) && j.round() < p.maxReminderRounds()) {
            // Max raised since this escalation was planned: send the extra reminder rounds first.
            jobs.finish(j.id(), "CANCELLED", "Max reminder rounds is now " + p.maxReminderRounds() + "; reminders continue");
            scheduling.reopenRound(s.id(), stage, j.round() + 1, j.anchorAt(), "Max reminder rounds raised");
            return;
        }

        Instant nominal = j.nominalDueAt();
        boolean isReminder = JobRow.ROUND.equals(j.kind()) && j.round() > 0;
        if (isReminder) {
            int alreadySent = j.round() - 1;
            if (j.round() > p.maxReminderRounds()) {
                jobs.finish(j.id(), "CANCELLED", "Max reminder rounds is now " + p.maxReminderRounds());
                scheduling.scheduleEscalation(s.id(), stage, alreadySent, j.anchorAt(), alreadySent > p.maxReminderRounds());
                return;
            }
            nominal = j.anchorAt().plus(p.reminderInterval());     // current interval, from the last real dispatch
        } else if (JobRow.ESCALATION.equals(j.kind()) && !j.payload().contains("immediate")) {
            nominal = j.anchorAt().plus(p.reminderInterval());
        }
        if (nominal.isAfter(now)) {
            jobs.reschedule(j.id(), nominal, q.nextAllowed(nominal), "Not yet due under current policy");
            return;
        }
        if (!q.isAllowed(now)) {
            jobs.reschedule(j.id(), nominal, q.nextAllowed(now), "Deferred by quiet hours");
            return;
        }

        if (JobRow.ROUND.equals(j.kind())) dispatchRound(s, j, stage, p, now);
        else escalate(s, j, stage, now);
    }

    private void dispatchRound(StudentRow s, JobRow j, Stage stage, Policy p, Instant now) {
        boolean form = stage == Stage.WAITING_PARENT_FORM;
        Purpose purpose = form ? (j.round() == 0 ? Purpose.FORM_INVITE : Purpose.FORM_REMINDER)
                               : (j.round() == 0 ? Purpose.APK_INVITE : Purpose.APK_REMINDER);
        if (form) tokens.ensureLiveToken(s.id());
        notifications.createIntents(new IntentRequest(s, stage.name(), purpose, j.logicalKey(), j.id(),
                Map.of("reminderRound", Integer.toString(j.round())), false, false, now));
        jobs.finish(j.id(), "DONE", j.round() == 0 ? "Initial round dispatched" : "Reminder round " + j.round() + " dispatched");
        if (j.round() < p.maxReminderRounds()) {
            scheduling.scheduleRound(s.id(), stage, j.round() + 1, now);
        } else {
            scheduling.scheduleEscalation(s.id(), stage, j.round(), now, false);
        }
    }

    private void escalate(StudentRow s, JobRow j, Stage stage, Instant now) {
        long ageHours = Duration.between(s.stageEnteredAt(), now).toHours();
        List<Map<String, Object>> problems = jdbc.sql("""
                select channel, recipient_role, destination, last_error from notification
                where student_id = :s and stage = :stage and status = 'PERMANENT_FAILURE'
                  and coalesce(last_error, '') not like :internal order by created_at
                """).param("s", s.id()).param("stage", stage.name()).param("internal", Worker.WORKER_GAVE_UP + "%").query((rs, n) -> {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("recipient", rs.getString("recipient_role"));
                    m.put("channel", rs.getString("channel"));
                    m.put("destination", rs.getString("destination"));
                    m.put("error", rs.getString("last_error"));
                    return m;
                }).list();
        Contacts c = students.contacts(s.id());
        String next = !problems.isEmpty()
                ? "Verify and correct the family's contact details (deliveries failed), then call the parent"
                : stage == Stage.WAITING_PARENT_FORM
                    ? "Call the parent (" + c.parentPhone() + ") and complete the form together; a resend is available"
                    : "Call the family and help the student install the app and log in";
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("stage", stage.name());
        details.put("stageAgeHours", ageHours);
        details.put("reminderRoundsSent", j.round());
        details.put("contactProblems", problems);
        details.put("nextRecommendedAction", next);
        attention.open(s.id(), AttentionService.ESCALATED, stage.name() + ":after-" + j.round(), details);
        notifications.createIntents(new IntentRequest(s, stage.name(), Purpose.ESCALATION, j.logicalKey(), j.id(),
                Map.of("attempts", Integer.toString(j.round())), false, false, now));
        jobs.finish(j.id(), "DONE", "Escalated to CRO; routine reminders stopped for this stage");
    }
}
