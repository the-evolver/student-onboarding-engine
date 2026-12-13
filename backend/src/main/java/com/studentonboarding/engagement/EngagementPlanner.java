package com.studentonboarding.engagement;

import com.studentonboarding.common.AppClock;
import com.studentonboarding.policy.Policy;
import com.studentonboarding.policy.PolicyService;
import com.studentonboarding.scheduler.JobRepository;
import com.studentonboarding.scheduler.JobRow;
import com.studentonboarding.scheduler.TickHook;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.UUID;

/**
 * Plans the daily "missing study log" check (default 18:00 IST) for today and tomorrow for every ACTIVE
 * student. Dedup key per student/rule/date; only for days the student was already active at check time.
 */
@Component
public class EngagementPlanner implements TickHook {
    private final JdbcClient jdbc;
    private final AppClock clock;
    private final PolicyService policy;
    private final JobRepository jobs;

    public EngagementPlanner(JdbcClient jdbc, AppClock clock, PolicyService policy, JobRepository jobs) {
        this.jdbc = jdbc;
        this.clock = clock;
        this.policy = policy;
        this.jobs = jobs;
    }

    @Override
    public int onTick() {
        PolicyService.Versioned pv = policy.current();
        Policy p = pv.policy();
        if (p.engagement() == null || !p.engagement().enabled()) return 0;
        Instant now = clock.now();
        LocalDate today = now.atZone(p.zone()).toLocalDate();
        LocalTime checkTime = LocalTime.parse(p.engagement().dailyLogCheckTime());
        int created = 0;
        for (LocalDate d : List.of(today, today.plusDays(1))) {
            Instant checkAt = d.atTime(checkTime).atZone(p.zone()).toInstant();
            List<UUID> ids = jdbc.sql("""
                    select s.id from student s where s.stage = 'ACTIVE' and s.onboarded_at < :checkAt
                      and not exists (select 1 from scheduled_job j where j.logical_key = s.id || ':LOG:' || :d || ':STUDENT')
                      and not exists (select 1 from study_log l where l.student_id = s.id and l.log_date = cast(:d as date))
                    """).param("checkAt", com.studentonboarding.common.Db.ts(checkAt)).param("d", d.toString()).query(UUID.class).list();
            for (UUID id : ids) {
                jobs.insert(id, "ACTIVE", JobRow.LOG_CHECK, 0, id + ":LOG:" + d + ":STUDENT", null, checkAt,
                        p.quietHours().nextAllowed(checkAt), pv.version(), "{\"date\":\"" + d + "\",\"target\":\"STUDENT\"}");
                created++;
            }
        }
        return created;
    }
}
