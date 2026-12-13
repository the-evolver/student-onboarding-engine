package com.studentonboarding.admin;

import com.studentonboarding.common.ApiException;
import com.studentonboarding.common.AppClock;
import com.studentonboarding.common.AuditService;
import com.studentonboarding.common.Db;
import com.studentonboarding.lifecycle.Stage;
import com.studentonboarding.lifecycle.StudentRepository;
import com.studentonboarding.lifecycle.StudentRow;
import com.studentonboarding.notify.NotificationService;
import com.studentonboarding.notify.NotificationService.IntentRequest;
import com.studentonboarding.notify.Purpose;
import com.studentonboarding.parent.TokenService;
import com.studentonboarding.policy.Policy;
import com.studentonboarding.policy.PolicyService;
import com.studentonboarding.scheduler.SchedulerService;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/** Audited admin controls. Every mutation takes the student lock, validates state, and writes audit_log. */
@Service
public class AdminControlService {
    private final StudentRepository students;
    private final SchedulerService scheduler;
    private final NotificationService notifications;
    private final TokenService tokens;
    private final PolicyService policy;
    private final AuditService audit;
    private final AppClock clock;
    private final JdbcClient jdbc;

    public AdminControlService(StudentRepository students, SchedulerService scheduler, NotificationService notifications,
                               TokenService tokens, PolicyService policy, AuditService audit, AppClock clock, JdbcClient jdbc) {
        this.students = students;
        this.scheduler = scheduler;
        this.notifications = notifications;
        this.tokens = tokens;
        this.policy = policy;
        this.audit = audit;
        this.clock = clock;
        this.jdbc = jdbc;
    }

    @Transactional
    public void pause(UUID id, String reason, String actor) {
        requireReason(reason);
        StudentRow s = students.lock(id);
        if (s.paused()) throw ApiException.conflict("ALREADY_PAUSED", "Student is already paused");
        if (s.stage() == Stage.PROSPECT) throw ApiException.conflict("NOT_ENROLLED", "Student is not enrolled");
        jdbc.sql("update student set paused_at = :now, version = version + 1 where id = :id").param("now", Db.ts(clock.now())).param("id", id).update();
        audit.record(actor, "PAUSE", id.toString(), reason, Map.of("stage", s.stage().name()));
    }

    @Transactional
    public void resume(UUID id, String reason, String actor) {
        requireReason(reason);
        StudentRow s = students.lock(id);
        if (!s.paused()) throw ApiException.conflict("NOT_PAUSED", "Student is not paused");
        jdbc.sql("update student set paused_at = null, version = version + 1 where id = :id").param("id", id).update();
        scheduler.onResume(id);
        audit.record(actor, "RESUME", id.toString(), reason, Map.of("stage", s.stage().name(), "pausedAt", s.pausedAt().toString()));
    }

    /**
     * Manual resend of the CURRENT step to the family. A distinct, audited intent (own logical key from the
     * client's requestId, so double-clicks are idempotent). Respects quiet hours; does not change the stage or
     * the automatic reminder count. Paused students require an explicit override.
     */
    @Transactional
    public Map<String, Object> resend(UUID id, String reason, boolean overridePause, String requestId, String actor) {
        requireReason(reason);
        if (requestId == null || !requestId.matches("[A-Za-z0-9-]{8,64}")) throw ApiException.badRequest("MALFORMED_REQUEST", "requestId is required");
        StudentRow s = students.lock(id);
        if (!s.stage().isWaiting()) {
            throw ApiException.conflict("NOTHING_TO_RESEND", "Current stage '" + s.stage().label + "' has no message to resend");
        }
        if (s.paused() && !overridePause) {
            throw ApiException.conflict("PAUSED_OVERRIDE_REQUIRED", "Student is paused; confirm the override to send anyway");
        }
        Purpose purpose = s.stage() == Stage.WAITING_PARENT_FORM ? Purpose.MANUAL_FORM_RESEND : Purpose.MANUAL_APK_RESEND;
        if (s.stage() == Stage.WAITING_PARENT_FORM) tokens.ensureLiveToken(id);   // rotates an expired link
        Policy p = policy.current().policy();
        Instant now = clock.now();
        Instant due = p.quietHours().nextAllowed(now);
        int created = notifications.createIntents(new IntentRequest(s, s.stage().name(), purpose,
                id + ":" + s.stage() + ":MANUAL:" + requestId, null, Map.of("reminderRound", "manual"), true, overridePause, due));
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("created", created);
        r.put("dueAt", due);
        r.put("deferredByQuietHours", due.isAfter(now));
        audit.record(actor, "RESEND", id.toString(), reason, Map.of("stage", s.stage().name(), "intents", created,
                "overridePause", overridePause, "requestId", requestId));
        return r;
    }

    @Transactional
    public Map<String, Object> reopenReminders(UUID id, String reason, String actor) {
        requireReason(reason);
        StudentRow s = students.lock(id);
        if (s.paused()) throw ApiException.conflict("PAUSED", "Resume the student first");
        int round = scheduler.reopenReminders(s);
        audit.record(actor, "REOPEN_REMINDERS", id.toString(), reason, Map.of("nextRound", round));
        return Map.of("nextRound", round);
    }

    /** Demo only: show the synthetic parent link to an authenticated admin (audited). */
    @Transactional
    public Map<String, Object> revealParentLink(UUID id, String actor) {
        if (!clock.isDemo()) throw ApiException.notFound("Not available");
        StudentRow s = students.lock(id);
        if (s.stage() != Stage.WAITING_PARENT_FORM) throw ApiException.conflict("NO_LINK", "Parent form is not pending");
        tokens.ensureLiveToken(id);
        audit.record(actor, "REVEAL_PARENT_LINK", id.toString(), "demo", null);
        return Map.of("link", tokens.currentLink(id).orElseThrow());
    }

    @Transactional
    public void resolveAttention(UUID attentionId, String reason, String actor) {
        requireReason(reason);
        int n = jdbc.sql("""
                update attention_item set resolved_at = :now, resolved_by = :a, resolution = :r
                where id = :id and resolved_at is null""")
                .param("now", Db.ts(clock.now())).param("a", actor).param("r", reason).param("id", attentionId).update();
        if (n == 0) {
            boolean exists = jdbc.sql("select count(*) from attention_item where id = :id").param("id", attentionId).query(Integer.class).single() > 0;
            if (!exists) throw ApiException.notFound("Unknown attention item");
            throw ApiException.conflict("ALREADY_RESOLVED", "Item is already resolved");
        }
        UUID student = jdbc.sql("select student_id from attention_item where id = :id").param("id", attentionId).query(UUID.class).single();
        audit.record(actor, "RESOLVE_ATTENTION", student.toString(), reason, Map.of("attentionId", attentionId.toString()));
    }

    @Transactional
    public PolicyService.Versioned updatePolicy(Policy p, String actor) {
        PolicyService.Versioned pv = policy.save(p, actor);
        scheduler.onPolicyChanged(pv);
        audit.record(actor, "UPDATE_POLICY", "policy", null, Map.of("version", pv.version()));
        return pv;
    }

    private static void requireReason(String reason) {
        if (reason == null || reason.isBlank() || reason.length() > 500) throw ApiException.badRequest("REASON_REQUIRED", "A reason (max 500 chars) is required");
    }
}
