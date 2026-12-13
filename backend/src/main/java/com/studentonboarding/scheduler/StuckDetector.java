package com.studentonboarding.scheduler;

import com.studentonboarding.common.AppClock;
import com.studentonboarding.common.Db;
import com.studentonboarding.policy.PolicyService;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;

/** Opens one STUCK attention item per stage episode when a waiting stage exceeds the threshold. */
@Component
public class StuckDetector implements TickHook {
    private final JdbcClient jdbc;
    private final AppClock clock;
    private final PolicyService policy;

    public StuckDetector(JdbcClient jdbc, AppClock clock, PolicyService policy) {
        this.jdbc = jdbc;
        this.clock = clock;
        this.policy = policy;
    }

    @Override
    public int onTick() {
        Instant now = clock.now();
        int hours = policy.current().policy().stuckThresholdHours();
        return jdbc.sql("""
                insert into attention_item(id, student_id, type, related_key, details, opened_at)
                select gen_random_uuid(), s.id, 'STUCK', s.stage || ':' || to_char(s.stage_entered_at at time zone 'UTC', 'YYYYMMDDHH24MISS'),
                       jsonb_build_object('stage', s.stage, 'stageEnteredAt', s.stage_entered_at, 'thresholdHours', :h,
                                          'nextRecommendedAction', 'Review the timeline and contact the family'),
                       :now
                from student s
                where s.stage in ('WAITING_PARENT_FORM','WAITING_FIRST_LOGIN') and s.stage_entered_at <= :cutoff
                  and not exists (select 1 from attention_item a where a.student_id = s.id and a.type = 'STUCK'
                      and a.related_key = s.stage || ':' || to_char(s.stage_entered_at at time zone 'UTC', 'YYYYMMDDHH24MISS'))
                """).param("h", hours).param("now", Db.ts(now)).param("cutoff", Db.ts(now.minus(Duration.ofHours(hours)))).update();
    }
}
