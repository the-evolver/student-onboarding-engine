package com.studentonboarding.scheduler;

import com.studentonboarding.common.AppClock;
import com.studentonboarding.common.AppProperties;
import com.studentonboarding.common.AttentionService;
import com.studentonboarding.common.Db;
import com.studentonboarding.notify.DeliveryService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Durable DB-backed worker. Claims due jobs and notifications in bounded batches with
 * FOR UPDATE SKIP LOCKED + leases; any number of workers/processes can run concurrently.
 * One failing item never stops the batch or affects other students.
 */
@Component
public class Worker {
    private static final Logger log = LoggerFactory.getLogger(Worker.class);
    private static final int MAX_JOB_ATTEMPTS = 5;
    /** Consecutive unexpected errors before a notification is given up: with capped backoff, about 4 hours. */
    private static final int MAX_WORKER_ERRORS = 10;
    /** last_error prefix of a give-up, so readers can tell an internal fault from a contact problem. */
    public static final String WORKER_GAVE_UP = "WORKER_GAVE_UP";

    public record RunSummary(int jobs, int notifications, int receipts, int leasesRecovered, int periodic) {
        public RunSummary plus(RunSummary o) {
            return new RunSummary(jobs + o.jobs, notifications + o.notifications, receipts + o.receipts,
                    leasesRecovered + o.leasesRecovered, periodic + o.periodic);
        }
        public int total() { return jobs + notifications + receipts; }
    }

    private final JobRepository jobs;
    private final JobProcessor processor;
    private final DeliveryService delivery;
    private final JdbcClient jdbc;
    private final AppClock clock;
    private final AttentionService attention;
    private final List<TickHook> hooks;
    private final AppProperties.Worker cfg;
    private final TransactionTemplate tx;
    private final String instanceId = "worker-" + UUID.randomUUID().toString().substring(0, 8);
    private volatile boolean enabled;

    public Worker(JobRepository jobs, JobProcessor processor, DeliveryService delivery, JdbcClient jdbc, AppClock clock,
                  AttentionService attention, List<TickHook> hooks, AppProperties props, PlatformTransactionManager tm) {
        this.jobs = jobs;
        this.processor = processor;
        this.delivery = delivery;
        this.jdbc = jdbc;
        this.clock = clock;
        this.attention = attention;
        this.hooks = hooks;
        this.cfg = props.worker();
        this.tx = new TransactionTemplate(tm);
        this.enabled = cfg.enabled();
    }

    public String instanceId() { return instanceId; }
    public boolean isEnabled() { return enabled; }
    public void setEnabled(boolean e) { this.enabled = e; }

    @Scheduled(fixedDelayString = "${app.worker.poll-ms}", initialDelay = 2000)
    public void tick() {
        if (!enabled) return;
        try {
            if (clock.isDemo()) clock.reload();   // pick up demo-clock moves made by another process
            runDue(instanceId);
        } catch (Exception e) {
            log.error("Worker tick failed", e);
        }
    }

    public RunSummary runDue() { return runDue(instanceId); }

    /** Process everything due "now" (per AppClock) until no due work remains. */
    public RunSummary runDue(String owner) {
        int recovered = recoverLeases();
        RunSummary total = new RunSummary(0, 0, 0, recovered, 0);
        for (int i = 0; i < 50; i++) {
            RunSummary r = runBatch(owner);
            total = total.plus(r);
            if (r.total() == 0) break;
        }
        int periodic = 0;
        for (TickHook h : hooks) {
            try { periodic += h.onTick(); } catch (Exception e) { log.error("Tick hook {} failed", h.getClass().getSimpleName(), e); }
        }
        if (periodic > 0) {  // periodic hooks may have created work due now (e.g. engagement checks)
            for (int i = 0; i < 50; i++) {
                RunSummary r = runBatch(owner);
                total = total.plus(r);
                if (r.total() == 0) break;
            }
        }
        return new RunSummary(total.jobs(), total.notifications(), total.receipts(), total.leasesRecovered(), periodic);
    }

    /** One bounded batch: claim jobs, then notifications, then poll delivery receipts. */
    public RunSummary runBatch(String owner) {
        Instant leaseUntil = Instant.now().plusSeconds(cfg.leaseSeconds());
        List<UUID> jobIds = jobs.claimDue(owner, cfg.batchSize(), leaseUntil);
        for (UUID id : jobIds) {
            try {
                processor.process(id, owner);
            } catch (Exception e) {
                log.warn("Job {} failed: {}", id, e.toString());
                jobs.recordFailure(id, e.getClass().getSimpleName() + ": " + e.getMessage(), clock.now().plusSeconds(60), MAX_JOB_ATTEMPTS);
                jobs.find(id).filter(j -> "FAILED".equals(j.status())).ifPresent(j ->
                        attention.open(j.studentId(), AttentionService.JOB_FAILED, j.id().toString(),
                                Map.of("kind", j.kind(), "stage", j.stage(), "error", String.valueOf(e.getMessage()))));
            }
        }
        List<UUID> notifIds = claimNotifications(owner, leaseUntil);
        for (UUID id : notifIds) {
            try {
                delivery.deliver(id, owner);
            } catch (Exception e) {
                log.warn("Delivery of {} failed: {}", id, e.toString());
                try {
                    tx.executeWithoutResult(st -> onDeliveryError(id, owner, e));
                } catch (Exception inner) {   // never let one row abort the batch; its lease expires and it is retried
                    log.error("Could not record delivery error for {}", id, inner);
                }
            }
        }
        List<UUID> accepted = jdbc.sql("select id from notification where status = 'ACCEPTED' order by sent_at limit :n")
                .param("n", cfg.batchSize()).query(UUID.class).list();
        int receipts = 0;  // only state changes count as progress, so a slow provider cannot make us spin
        for (UUID id : accepted) {
            try { if (delivery.pollReceipt(id)) receipts++; } catch (Exception e) { log.warn("Receipt poll {} failed: {}", id, e.toString()); }
        }
        return new RunSummary(jobIds.size(), notifIds.size(), receipts, 0, 0);
    }

    /**
     * An unexpected error escaped delivery. A row already marked SENDING may have reached the provider, so it
     * becomes UNKNOWN and goes through provider reconciliation before any resend. Every row backs off
     * (1, 2, 4 ... 60 min) instead of being reclaimed straight away. The count resets whenever delivery makes
     * progress; after MAX_WORKER_ERRORS in a row the message is given up and raised for a human, in the same
     * transaction so a give-up is never left without its attention item.
     */
    private void onDeliveryError(UUID id, String owner, Exception e) {
        String error = "Worker error: " + e.getClass().getSimpleName() + ": " + e.getMessage();
        List<Map<String, Object>> rows = jdbc.sql("""
                update notification set worker_errors = worker_errors + 1, last_error = :e,
                    status = case when status = 'SENDING' then 'UNKNOWN' else status end,
                    due_at = cast(:now as timestamptz) + interval '1 minute' * least(60, power(2, least(worker_errors, 6))),
                    lease_owner = null, lease_until = null
                where id = :id and lease_owner = :o
                returning worker_errors, status, student_id, channel, destination, purpose
                """).param("e", error).param("now", Db.ts(clock.now())).param("id", id).param("o", owner)
                .query().listOfRows();
        if (rows.isEmpty() || ((Number) rows.get(0).get("worker_errors")).intValue() < MAX_WORKER_ERRORS) return;
        Map<String, Object> r = rows.get(0);
        boolean maybeSent = "UNKNOWN".equals(r.get("status"));
        jdbc.sql("update notification set status = 'PERMANENT_FAILURE', last_error = :e, status_note = :note where id = :id")
                .param("e", WORKER_GAVE_UP + ": " + error)
                .param("note", "Given up after " + MAX_WORKER_ERRORS + " internal errors in a row (not a contact problem)")
                .param("id", id).update();
        attention.open((UUID) r.get("student_id"), maybeSent ? AttentionService.DELIVERY_UNKNOWN : AttentionService.SEND_FAILED,
                id.toString(), Map.of("channel", r.get("channel"), "destination", r.get("destination"),
                        "purpose", r.get("purpose"), "error", error));
    }

    private List<UUID> claimNotifications(String owner, Instant leaseUntil) {
        Instant realNow = Instant.now();
        return jdbc.sql("""
                update notification set lease_owner = :o, lease_until = :lease
                where id in (
                    select n.id from notification n join student s on s.id = n.student_id
                    where (s.paused_at is null or n.pause_override)
                      and ( (n.status in ('QUEUED','DEFERRED','RETRYABLE_FAILURE','UNKNOWN') and n.due_at <= :now and n.lease_owner is null)
                         or (n.status in ('QUEUED','DEFERRED','RETRYABLE_FAILURE','UNKNOWN','SENDING') and n.lease_until < :realNow) )
                    order by n.due_at limit :n
                    for update of n skip locked)
                returning id
                """).param("o", owner).param("lease", Db.ts(leaseUntil)).param("now", Db.ts(clock.now()))
                .param("realNow", Db.ts(realNow)).param("n", cfg.batchSize()).query(UUID.class).list();
    }

    private int recoverLeases() {
        return jobs.recoverExpiredLeases(Instant.now());
    }
}
