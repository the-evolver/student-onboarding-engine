package com.studentonboarding.scheduler;

import com.studentonboarding.common.ApiException;
import com.studentonboarding.common.AppClock;
import com.studentonboarding.common.Db;
import com.studentonboarding.lifecycle.Stage;
import com.studentonboarding.lifecycle.StudentRow;
import com.studentonboarding.notify.NotificationService;
import com.studentonboarding.policy.Policy;
import com.studentonboarding.policy.PolicyService;
import com.studentonboarding.policy.QuietHours;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.UUID;

/** Stage-level scheduling operations used by lifecycle code and admin controls. */
@Service
public class SchedulerService {
    private final JobRepository jobs;
    private final JobScheduling scheduling;
    private final JobProcessor processor;
    private final NotificationService notifications;
    private final PolicyService policy;
    private final AppClock clock;
    private final JdbcClient jdbc;

    public SchedulerService(JobRepository jobs, JobScheduling scheduling, JobProcessor processor,
                            NotificationService notifications, PolicyService policy, AppClock clock, JdbcClient jdbc) {
        this.jobs = jobs;
        this.scheduling = scheduling;
        this.processor = processor;
        this.notifications = notifications;
        this.policy = policy;
        this.clock = clock;
        this.jdbc = jdbc;
    }

    /** Create the stage's initial round and, if within the send window, dispatch it in this transaction. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void startStage(UUID studentId, Stage stage) {
        JobRow round0 = scheduling.scheduleRound(studentId, stage, 0, null);
        processor.runInlineIfDue(studentId, round0);
    }

    /** Cancel pending jobs and unsent intents of a stage that is complete or obsolete. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void stopStage(UUID studentId, Stage stage, String reason) {
        jobs.cancelForStage(studentId, stage.name(), reason);
        notifications.cancelUnsentForStage(studentId, stage.name(), reason);
    }

    /** Resume after pause: overdue work is rescheduled ONCE to the next allowed instant. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void onResume(UUID studentId) {
        Instant now = clock.now();
        QuietHours q = policy.current().policy().quietHours();
        for (JobRow j : jobs.pendingForStudent(studentId)) {
            if (j.dueAt().isBefore(now)) jobs.reschedule(j.id(), j.nominalDueAt(), q.nextAllowed(now), "Resumed; overdue work rescheduled once");
        }
    }

    /**
     * Apply a new policy to PENDING work: reminder due times are recomputed from the last round's real
     * dispatch time (not from the edit time); quiet-hours changes move deferred work; lowering the max below
     * the rounds already sent escalates once. Completed sends are never touched.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void onPolicyChanged(PolicyService.Versioned pv) {
        Policy p = pv.policy();
        QuietHours q = p.quietHours();
        Instant now = clock.now();
        String note = "Recomputed for policy v" + pv.version();
        for (JobRow j : jobs.allPending()) {
            if (JobRow.ROUND.equals(j.kind()) && j.round() > 0) {
                int sent = j.round() - 1;
                if (j.round() > p.maxReminderRounds()) {
                    jobs.finish(j.id(), "CANCELLED", "Max reminder rounds reduced to " + p.maxReminderRounds());
                    scheduling.scheduleEscalation(j.studentId(), Stage.valueOf(j.stage()), sent, j.anchorAt(), sent > p.maxReminderRounds());
                    continue;
                }
                Instant nominal = j.anchorAt().plus(p.reminderInterval());
                jobs.reschedule(j.id(), nominal, q.nextAllowed(nominal), note);
            } else if (JobRow.ESCALATION.equals(j.kind()) && j.round() < p.maxReminderRounds()) {
                // Max raised while an escalation was pending: reminders continue instead of escalating.
                jobs.finish(j.id(), "CANCELLED", "Max reminder rounds raised to " + p.maxReminderRounds() + "; reminders continue");
                scheduling.reopenRound(j.studentId(), Stage.valueOf(j.stage()), j.round() + 1, j.anchorAt(), note);
            } else if (JobRow.ESCALATION.equals(j.kind()) && !j.payload().contains("immediate")) {
                Instant nominal = j.anchorAt().plus(p.reminderInterval());
                jobs.reschedule(j.id(), nominal, q.nextAllowed(nominal), note);
            } else if (JobRow.ROUND.equals(j.kind()) || JobRow.ESCALATION.equals(j.kind())) {
                jobs.reschedule(j.id(), j.nominalDueAt(), q.nextAllowed(j.nominalDueAt()), note);
            }
        }
        jdbc.sql("update notification set due_at = :due where status = 'DEFERRED'")
                .param("due", Db.ts(q.nextAllowed(now))).update();
    }

    /** Admin explicitly re-opens automatic reminders for an escalated stage (does not reset counters). */
    @Transactional(propagation = Propagation.MANDATORY)
    public int reopenReminders(StudentRow s) {
        if (!s.stage().isWaiting()) throw ApiException.conflict("NOT_WAITING", "Student is not in a waiting stage");
        Integer pending = jdbc.sql("""
                select count(*) from scheduled_job where student_id = :s and stage = :st and status in ('PENDING','RUNNING')
                and kind in ('ROUND','ESCALATION')""").param("s", s.id()).param("st", s.stage().name()).query(Integer.class).single();
        if (pending > 0) throw ApiException.conflict("REMINDERS_ACTIVE", "Automatic reminders are still active for this stage");
        Integer last = jdbc.sql("select coalesce(max(round), 0) from scheduled_job where student_id = :s and stage = :st and kind = 'ROUND' and status = 'DONE'")
                .param("s", s.id()).param("st", s.stage().name()).query(Integer.class).single();
        if (last >= policy.current().policy().maxReminderRounds()) {
            throw ApiException.conflict("MAX_REACHED", "Already sent " + last + " reminder rounds; increase the maximum in Configuration first");
        }
        JobRow next = scheduling.reopenRound(s.id(), s.stage(), last + 1, clock.now(), "Reopened by admin");
        if (!"PENDING".equals(next.status())) {
            throw ApiException.conflict("ROUND_NOT_REOPENED", "Reminder round " + (last + 1) + " is " + next.status() + " and could not be reopened");
        }
        return last + 1;
    }
}
