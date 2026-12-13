package com.studentonboarding.enrollment;

import com.studentonboarding.common.ApiException;
import com.studentonboarding.common.AppClock;
import com.studentonboarding.common.AuditService;
import com.studentonboarding.common.Db;
import com.studentonboarding.common.Hashing;
import com.studentonboarding.lifecycle.LifecycleService;
import com.studentonboarding.lifecycle.Stage;
import com.studentonboarding.lifecycle.StudentRepository;
import com.studentonboarding.lifecycle.StudentRow;
import com.studentonboarding.scheduler.SchedulerService;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Single enrollment path for payment webhooks and admin trial grants. In ONE transaction: record the
 * inbound event (idempotency ledger), create or reuse the enrollment, move PROSPECT -> WAITING_PARENT_FORM,
 * create the parent token and the initial invitation round (+ CRO alert) and the first reminder.
 * Callers acknowledge only after this commits.
 */
@Service
public class EnrollmentService {
    public static final String DEFAULT_PROGRAM = "STANDARD";

    public record Result(String outcome, UUID enrollmentId, UUID studentId, String enrollmentCode, String stage) {}

    private record StoredEvent(String payloadHash, UUID enrollmentId, UUID studentId, String outcome) {}

    private final JdbcClient jdbc;
    private final AppClock clock;
    private final StudentRepository students;
    private final LifecycleService lifecycle;
    private final SchedulerService scheduler;
    private final AuditService audit;

    public EnrollmentService(JdbcClient jdbc, AppClock clock, StudentRepository students, LifecycleService lifecycle,
                             SchedulerService scheduler, AuditService audit) {
        this.jdbc = jdbc;
        this.clock = clock;
        this.students = students;
        this.lifecycle = lifecycle;
        this.scheduler = scheduler;
        this.audit = audit;
    }

    @Transactional
    public Result enrollFromPayment(String eventId, String paymentId, String enrollmentCode, String programKey, String payloadHash) {
        Optional<Result> dup = duplicate("PAYMENT_WEBHOOK", eventId, payloadHash);
        if (dup.isPresent()) return dup.get();
        StudentRow s = students.findByEnrollmentCode(enrollmentCode)
                .orElseThrow(() -> ApiException.notFound("Unknown enrollment code '" + enrollmentCode + "'. Create the prospect first; nothing was recorded."));
        return enroll(s.id(), "PAYMENT", "PAYMENT_WEBHOOK", eventId, payloadHash, programKey, paymentId, "payment-webhook");
    }

    @Transactional
    public Result grantTrial(UUID studentId, String idempotencyKey, String programKey, String actor) {
        String hash = Hashing.sha256Hex(studentId + "|" + programKey);
        Optional<Result> dup = duplicate("ADMIN_TRIAL", idempotencyKey, hash);
        if (dup.isPresent()) return dup.get();
        students.get(studentId);
        Result r = enroll(studentId, "TRIAL", "ADMIN_TRIAL", idempotencyKey, hash, programKey, "trial:" + idempotencyKey, actor);
        audit.record(actor, "GRANT_TRIAL", studentId.toString(), null, Map.of("outcome", r.outcome(), "programKey", programKey));
        return r;
    }

    private Result enroll(UUID studentId, String source, String eventSource, String eventId, String payloadHash,
                          String programKey, String reference, String actor) {
        StudentRow s = students.lock(studentId);  // serializes concurrent duplicates for this student
        Instant now = clock.now();
        int inserted = jdbc.sql("""
                insert into inbound_event(id, source, event_id, payload_hash, student_id, outcome, received_at)
                values (:id, :src, :eid, :h, :s, 'PROCESSING', :now) on conflict (source, event_id) do nothing
                """).param("id", UUID.randomUUID()).param("src", eventSource).param("eid", eventId).param("h", payloadHash)
                .param("s", studentId).param("now", Db.ts(now)).update();
        if (inserted == 0) return duplicate(eventSource, eventId, payloadHash).orElseThrow();

        Optional<Object[]> existing = jdbc.sql("select id, source, paid_at from enrollment where student_id = :s and program_key = :p")
                .param("s", studentId).param("p", programKey)
                .query((rs, n) -> new Object[]{rs.getObject("id", UUID.class), rs.getString("source"), Db.inst(rs, "paid_at")}).optional();
        UUID enrollmentId;
        String outcome;
        if (existing.isPresent()) {
            enrollmentId = (UUID) existing.get()[0];
            outcome = "ALREADY_ENROLLED";
            if ("PAYMENT".equals(source) && existing.get()[2] == null) {
                jdbc.sql("update enrollment set payment_reference = :ref, paid_at = :now where id = :id")
                        .param("ref", reference).param("now", Db.ts(now)).param("id", enrollmentId).update();
                outcome = "ALREADY_ENROLLED_PAYMENT_RECORDED";
                audit.record(actor, "PAYMENT_AFTER_TRIAL", studentId.toString(), null, Map.of("paymentId", reference));
            }
        } else {
            if (s.stage() != Stage.PROSPECT) {
                throw ApiException.conflict("ALREADY_ONBOARDING", "Student is already onboarding under another program; renewals are out of scope for v1");
            }
            enrollmentId = UUID.randomUUID();
            jdbc.sql("""
                    insert into enrollment(id, student_id, program_key, source, source_reference, payment_reference, paid_at, created_at)
                    values (:id, :s, :p, :src, :ref, :pref, :paid, :now)
                    """).param("id", enrollmentId).param("s", studentId).param("p", programKey).param("src", source)
                    .param("ref", reference).param("pref", "PAYMENT".equals(source) ? reference : null)
                    .param("paid", "PAYMENT".equals(source) ? Db.ts(now) : null).param("now", Db.ts(now)).update();
            jdbc.sql("update student set apk_code = coalesce(apk_code, :c) where id = :id")
                    .param("c", Hashing.randomToken(12)).param("id", studentId).update();
            lifecycle.transition(studentId, Stage.PROSPECT, Stage.WAITING_PARENT_FORM,
                    "PAYMENT".equals(source) ? "Enrolled by payment " + reference : "Trial granted by " + actor);
            scheduler.startStage(studentId, Stage.WAITING_PARENT_FORM);
            outcome = "ENROLLED";
        }
        jdbc.sql("update inbound_event set enrollment_id = :e, outcome = :o where source = :src and event_id = :eid")
                .param("e", enrollmentId).param("o", outcome).param("src", eventSource).param("eid", eventId).update();
        return new Result(outcome, enrollmentId, studentId, s.enrollmentCode(), students.get(studentId).stage().name());
    }

    /** Same event id: identical payload -> original result; different payload -> 409. */
    private Optional<Result> duplicate(String source, String eventId, String payloadHash) {
        Optional<StoredEvent> ev = jdbc.sql("select payload_hash, enrollment_id, student_id, outcome from inbound_event where source = :s and event_id = :e")
                .param("s", source).param("e", eventId)
                .query((rs, n) -> new StoredEvent(rs.getString("payload_hash"), rs.getObject("enrollment_id", UUID.class),
                        rs.getObject("student_id", UUID.class), rs.getString("outcome"))).optional();
        if (ev.isEmpty()) return Optional.empty();
        if (!ev.get().payloadHash().equals(payloadHash)) {
            throw ApiException.conflict("IDEMPOTENCY_KEY_REUSED", "Event id/idempotency key was already used with a different payload");
        }
        StudentRow s = students.get(ev.get().studentId());
        return Optional.of(new Result("DUPLICATE_IGNORED", ev.get().enrollmentId(), s.id(), s.enrollmentCode(), s.stage().name()));
    }
}
