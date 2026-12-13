package com.studentonboarding.engagement;

import com.studentonboarding.common.ApiException;
import com.studentonboarding.common.AppClock;
import com.studentonboarding.common.Db;
import com.studentonboarding.lifecycle.Stage;
import com.studentonboarding.lifecycle.StudentRepository;
import com.studentonboarding.lifecycle.StudentRow;
import com.studentonboarding.policy.PolicyService;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Stage 6 slice: daily study log submission (cancels that day's pending nudges). */
@Service
public class EngagementService {
    private final JdbcClient jdbc;
    private final AppClock clock;
    private final StudentRepository students;
    private final PolicyService policy;

    public EngagementService(JdbcClient jdbc, AppClock clock, StudentRepository students, PolicyService policy) {
        this.jdbc = jdbc;
        this.clock = clock;
        this.students = students;
        this.policy = policy;
    }

    public LocalDate today() {
        return clock.now().atZone(policy.current().policy().zone()).toLocalDate();
    }

    @Transactional
    public Map<String, Object> submitLog(UUID studentId, LocalDate date) {
        StudentRow s = students.lock(studentId);
        if (s.stage() != Stage.ACTIVE) throw ApiException.conflict("NOT_ACTIVE", "Daily logs start after onboarding is complete");
        LocalDate d = date == null ? today() : date;
        if (d.isAfter(today()) || d.isBefore(today().minusDays(7))) throw ApiException.badRequest("INVALID_DATE", "Log date must be within the last 7 days");
        int inserted = jdbc.sql("insert into study_log(student_id, log_date, submitted_at) values (:s, :d, :now) on conflict do nothing")
                .param("s", studentId).param("d", d).param("now", Db.ts(clock.now())).update();
        String prefix = studentId + ":LOG:" + d + ":";
        int jobs = jdbc.sql("update scheduled_job set status = 'CANCELLED', outcome = 'Study log submitted' where logical_key like :p and status in ('PENDING','RUNNING')")
                .param("p", prefix + "%").update();
        jdbc.sql("update notification set status = 'CANCELLED', status_note = 'Study log submitted' where logical_key like :p and status in ('QUEUED','DEFERRED','RETRYABLE_FAILURE')")
                .param("p", prefix + "%").update();
        return Map.of("date", d.toString(), "recorded", inserted == 1, "cancelledNudges", jobs);
    }

    public List<String> recentLogs(UUID studentId) {
        return jdbc.sql("select log_date::text from study_log where student_id = :s order by log_date desc limit 14")
                .param("s", studentId).query(String.class).list();
    }
}
