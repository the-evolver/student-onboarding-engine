package com.studentonboarding.scheduler;

import com.studentonboarding.common.AppClock;
import com.studentonboarding.common.Db;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public class JobRepository {
    private final JdbcClient jdbc;
    private final AppClock clock;

    public JobRepository(JdbcClient jdbc, AppClock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    /** Idempotent by logical key. @return the job (new or existing). */
    public JobRow insert(UUID studentId, String stage, String kind, int round, String logicalKey, Instant anchor,
                         Instant nominal, Instant due, int policyVersion, String payloadJson) {
        Instant now = clock.now();
        jdbc.sql("""
                insert into scheduled_job(id, student_id, stage, kind, round, logical_key, anchor_at, nominal_due_at, due_at,
                    status, policy_version, payload, created_at, updated_at)
                values (:id, :s, :stage, :kind, :round, :key, :anchor, :nominal, :due, 'PENDING', :pv, cast(:payload as jsonb), :now, :now)
                on conflict (logical_key) do nothing
                """).param("id", UUID.randomUUID()).param("s", studentId).param("stage", stage).param("kind", kind)
                .param("round", round).param("key", logicalKey).param("anchor", Db.ts(anchor)).param("nominal", Db.ts(nominal))
                .param("due", Db.ts(due)).param("pv", policyVersion).param("payload", payloadJson == null ? "{}" : payloadJson)
                .param("now", Db.ts(now)).update();
        return findByKey(logicalKey).orElseThrow();
    }

    public Optional<JobRow> findByKey(String key) {
        return jdbc.sql("select " + JobRow.COLS + " from scheduled_job where logical_key = :k").param("k", key).query(JobRow.MAPPER).optional();
    }

    public Optional<JobRow> find(UUID id) {
        return jdbc.sql("select " + JobRow.COLS + " from scheduled_job where id = :id").param("id", id).query(JobRow.MAPPER).optional();
    }

    public JobRow lock(UUID id) {
        return jdbc.sql("select " + JobRow.COLS + " from scheduled_job where id = :id for update").param("id", id).query(JobRow.MAPPER).single();
    }

    public List<JobRow> pendingForStudent(UUID studentId) {
        return jdbc.sql("select " + JobRow.COLS + " from scheduled_job where student_id = :s and status = 'PENDING' order by due_at")
                .param("s", studentId).query(JobRow.MAPPER).list();
    }

    public List<JobRow> allPending() {
        return jdbc.sql("select " + JobRow.COLS + " from scheduled_job where status = 'PENDING' order by due_at").query(JobRow.MAPPER).list();
    }

    public void finish(UUID id, String status, String outcome) {
        jdbc.sql("""
                update scheduled_job set status = :st, outcome = :o, lease_owner = null, lease_until = null, updated_at = :now
                where id = :id
                """).param("st", status).param("o", outcome).param("now", Db.ts(clock.now())).param("id", id).update();
    }

    /** Back to PENDING with new due times (deferred by quiet hours, recomputed policy, or held). */
    public void reschedule(UUID id, Instant nominal, Instant due, String outcome) {
        jdbc.sql("""
                update scheduled_job set status = 'PENDING', nominal_due_at = :nominal, due_at = :due, outcome = :o,
                    lease_owner = null, lease_until = null, updated_at = :now where id = :id
                """).param("nominal", Db.ts(nominal)).param("due", Db.ts(due)).param("o", outcome)
                .param("now", Db.ts(clock.now())).param("id", id).update();
    }

    /**
     * Re-open a CANCELLED or FAILED job with the same logical key (admin reopened reminders, or the policy
     * changed back). A FAILED job starts over with a fresh attempt budget.
     */
    public int revive(String logicalKey, Instant anchor, Instant nominal, Instant due, int policyVersion, String payloadJson,
                      String outcome) {
        return jdbc.sql("""
                update scheduled_job set status = 'PENDING', anchor_at = :anchor, nominal_due_at = :nominal, due_at = :due,
                    policy_version = :pv, payload = cast(:payload as jsonb), outcome = :o, attempts = 0, last_error = null,
                    lease_owner = null, lease_until = null, updated_at = :now
                where logical_key = :k and status in ('CANCELLED','FAILED')
                """).param("anchor", Db.ts(anchor)).param("nominal", Db.ts(nominal)).param("due", Db.ts(due))
                .param("pv", policyVersion).param("payload", payloadJson == null ? "{}" : payloadJson).param("o", outcome)
                .param("now", Db.ts(clock.now())).param("k", logicalKey).update();
    }

    public int cancelForStage(UUID studentId, String stage, String reason) {
        return jdbc.sql("""
                update scheduled_job set status = 'CANCELLED', outcome = :r, lease_owner = null, lease_until = null, updated_at = :now
                where student_id = :s and stage = :stage and status in ('PENDING','RUNNING')
                """).param("r", reason).param("now", Db.ts(clock.now())).param("s", studentId).param("stage", stage).update();
    }

    /** Atomically lease a batch of due jobs (FOR UPDATE SKIP LOCKED: concurrent workers never share a job). */
    public List<UUID> claimDue(String owner, int batch, Instant leaseUntil) {
        return jdbc.sql("""
                update scheduled_job set status = 'RUNNING', lease_owner = :o, lease_until = :lease, updated_at = :now
                where id in (
                    select j.id from scheduled_job j join student s on s.id = j.student_id
                    where j.status = 'PENDING' and j.due_at <= :now and s.paused_at is null
                    order by j.due_at limit :n
                    for update of j skip locked)
                returning id
                """).param("o", owner).param("lease", Db.ts(leaseUntil)).param("now", Db.ts(clock.now())).param("n", batch)
                .query(UUID.class).list();
    }

    /** Leases are wall-clock (process liveness), not business time. */
    public int recoverExpiredLeases(Instant realNow) {
        return jdbc.sql("""
                update scheduled_job set status = 'PENDING', lease_owner = null, lease_until = null,
                    outcome = 'lease expired; recovered'
                where status = 'RUNNING' and lease_until < :t
                """).param("t", Db.ts(realNow)).update();
    }

    public void recordFailure(UUID id, String error, Instant retryAt, int maxAttempts) {
        jdbc.sql("""
                update scheduled_job set attempts = attempts + 1, last_error = :e,
                    status = case when attempts + 1 >= :max then 'FAILED' else 'PENDING' end,
                    due_at = :retry, lease_owner = null, lease_until = null, updated_at = :now
                where id = :id
                """).param("e", error).param("max", maxAttempts).param("retry", Db.ts(retryAt))
                .param("now", Db.ts(clock.now())).param("id", id).update();
    }
}
