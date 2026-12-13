package com.studentonboarding.scheduler;

import com.studentonboarding.common.AppClock;
import com.studentonboarding.lifecycle.Stage;
import com.studentonboarding.policy.Policy;
import com.studentonboarding.policy.PolicyService;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.UUID;

/**
 * Creates onboarding jobs with nominal and effective (quiet-hours adjusted) due times.
 * Rounds form a chain: round N+1 is created only when round N actually dispatches, anchored to that
 * dispatch time. So at most one round is ever pending per stage: a clock jump or a long pause can
 * produce at most one overdue round, and the next one is scheduled from the time it really went out.
 */
@Component
public class JobScheduling {
    private final JobRepository jobs;
    private final PolicyService policy;
    private final AppClock clock;

    public JobScheduling(JobRepository jobs, PolicyService policy, AppClock clock) {
        this.jobs = jobs;
        this.policy = policy;
        this.clock = clock;
    }

    public static String roundKey(UUID studentId, String stage, int round) {
        return studentId + ":" + stage + ":ROUND:" + round;
    }

    public JobRow scheduleRound(UUID studentId, Stage stage, int round, Instant anchor) {
        PolicyService.Versioned pv = policy.current();
        Policy p = pv.policy();
        Instant nominal = round == 0 ? clock.now() : anchor.plus(p.reminderInterval());
        return jobs.insert(studentId, stage.name(), JobRow.ROUND, round, roundKey(studentId, stage.name(), round),
                anchor, nominal, p.quietHours().nextAllowed(nominal), pv.version(), null);
    }

    /** Like scheduleRound, but revives the round if it was cancelled or failed earlier. */
    public JobRow reopenRound(UUID studentId, Stage stage, int round, Instant anchor, String outcome) {
        PolicyService.Versioned pv = policy.current();
        Policy p = pv.policy();
        Instant nominal = anchor.plus(p.reminderInterval());
        String key = roundKey(studentId, stage.name(), round);
        if (jobs.revive(key, anchor, nominal, p.quietHours().nextAllowed(nominal), pv.version(), null, outcome) == 1) {
            return jobs.findByKey(key).orElseThrow();
        }
        return scheduleRound(studentId, stage, round, anchor);
    }

    /**
     * Escalation after the last reminder round. Key includes the round count, so the same episode is
     * escalated once, while a stage whose reminders an admin explicitly reopened can escalate again later.
     * immediate = policy max was reduced below the rounds already sent.
     */
    public JobRow scheduleEscalation(UUID studentId, Stage stage, int roundsSent, Instant anchor, boolean immediate) {
        PolicyService.Versioned pv = policy.current();
        Policy p = pv.policy();
        Instant nominal = immediate ? clock.now() : anchor.plus(p.reminderInterval());
        String key = studentId + ":" + stage + ":ESCALATION:after-" + roundsSent;
        String payload = immediate ? "{\"immediate\":true}" : null;
        // An escalation cancelled because the max was raised is revived if the max is lowered again.
        if (jobs.revive(key, anchor, nominal, p.quietHours().nextAllowed(nominal), pv.version(), payload, "Escalation rescheduled") == 1) {
            return jobs.findByKey(key).orElseThrow();
        }
        return jobs.insert(studentId, stage.name(), JobRow.ESCALATION, roundsSent, key, anchor, nominal,
                p.quietHours().nextAllowed(nominal), pv.version(), payload);
    }
}
