package com.studentonboarding.notify;

import com.studentonboarding.common.AppClock;
import com.studentonboarding.common.Db;
import com.studentonboarding.lifecycle.Contacts;
import com.studentonboarding.lifecycle.StudentRepository;
import com.studentonboarding.lifecycle.StudentRow;
import com.studentonboarding.policy.Policy;
import com.studentonboarding.policy.PolicyService;
import com.studentonboarding.policy.Templates;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Creates notification intents (the outbox). Every message in the system - automatic rounds,
 * escalations, fallbacks and admin resends - is created here and delivered by DeliveryService.
 * Logical key = groupKey:ROLE:CHANNEL; the unique constraint makes creation idempotent.
 */
@Service
public class NotificationService {
    public static final String LINK_MARKER = "<onboarding-link>";
    public static final String APK_MARKER = "<apk-link>";

    public record IntentRequest(StudentRow student, String stage, Purpose purpose, String groupKey, UUID jobId,
                                Map<String, String> extraVars, boolean manual, boolean pauseOverride, Instant dueAt) {}

    private final JdbcClient jdbc;
    private final AppClock clock;
    private final PolicyService policy;
    private final StudentRepository students;

    public NotificationService(JdbcClient jdbc, AppClock clock, PolicyService policy, StudentRepository students) {
        this.jdbc = jdbc;
        this.clock = clock;
        this.policy = policy;
        this.students = students;
    }

    /** @return number of new intents (excluding visibly skipped recipients). */
    @Transactional(propagation = Propagation.MANDATORY)
    public int createIntents(IntentRequest r) {
        Policy p = policy.current().policy();
        Contacts c = students.contacts(r.student().id());
        Map<String, String> vars = vars(r.student(), c, r.extraVars());
        int created = 0;
        for (Role role : r.purpose().roles) {
            List<Channel> channels = channelsFor(role, r.purpose(), c, p);
            String body = Templates.render(p.templates().get(r.purpose().templatePrefix + "." + role), vars);
            if (channels.isEmpty()) {
                insertSkipped(r, role, p, role == Role.STUDENT
                        ? "Skipped: student mobile not provided (optional recipient)"
                        : "Skipped: no destination on file for " + role.name().toLowerCase(), body);
                continue;
            }
            for (Channel ch : channels) {
                created += insert(r, role, ch, destination(c, role, ch), body, null, null);
            }
        }
        return created;
    }

    /** First channel (in policy order) with a destination; parents also get EMAIL for parent-form messages. */
    static List<Channel> channelsFor(Role role, Purpose purpose, Contacts c, Policy p) {
        List<Channel> out = new ArrayList<>();
        for (String name : p.channelOrder().get(role.name())) {
            Channel ch = Channel.valueOf(name);
            if (destination(c, role, ch) != null) { out.add(ch); break; }
        }
        if (role == Role.PARENT && purpose.parentAlsoEmail && !out.contains(Channel.EMAIL) && destination(c, role, Channel.EMAIL) != null) {
            out.add(Channel.EMAIL);
        }
        return out;
    }

    public static String destination(Contacts c, Role role, Channel ch) {
        String d = switch (role) {
            case PARENT -> ch == Channel.EMAIL ? c.parentEmail() : c.parentPhone();
            case STUDENT -> ch == Channel.EMAIL ? null : c.studentPhone();
            case CRO -> ch == Channel.EMAIL ? c.croEmail() : c.croPhone();
        };
        return d == null || d.isBlank() ? null : d;
    }

    private Map<String, String> vars(StudentRow s, Contacts c, Map<String, String> extra) {
        Map<String, String> v = new HashMap<>();
        v.put("parentName", c.parentName());
        v.put("studentFirstName", s.firstName());
        v.put("croName", c.croName());
        v.put("croPhone", c.croPhone() == null ? "" : c.croPhone());
        v.put("enrollmentCode", s.enrollmentCode());
        v.put("stageLabel", s.stage().label);
        long hours = s.stageEnteredAt() == null ? 0 : Duration.between(s.stageEnteredAt(), clock.now()).toHours();
        v.put("stageAgeHours", Long.toString(hours));
        v.put("link", LINK_MARKER);
        v.put("apkLink", APK_MARKER);
        if (extra != null) v.putAll(extra);
        return v;
    }

    /** Fallback intent on another channel for the same recipient, inside the same group (round). */
    @Transactional(propagation = Propagation.MANDATORY)
    public int insertFallback(NotificationRow failed, Channel ch, String destination) {
        IntentRequest r = new IntentRequest(null, failed.stage(), failed.purpose(), failed.groupKey(), failed.jobId(),
                null, failed.manual(), failed.pauseOverride(), clock.now());
        return insert(r, failed.role(), ch, destination, failed.renderedBody(), failed.id(), "Fallback after " + failed.channel() + " failure", failed.studentId());
    }

    private int insert(IntentRequest r, Role role, Channel ch, String dest, String body, UUID fallbackOf, String note) {
        return insert(r, role, ch, dest, body, fallbackOf, note, r.student().id());
    }

    private int insert(IntentRequest r, Role role, Channel ch, String dest, String body, UUID fallbackOf, String note, UUID studentId) {
        String linkKind = body.contains(LINK_MARKER) ? "ONBOARDING_LINK" : body.contains(APK_MARKER) ? "APK_LINK" : null;
        return jdbc.sql("""
                insert into notification(id, job_id, student_id, stage, purpose, recipient_role, channel, destination,
                    rendered_body, link_kind, logical_key, manual, pause_override, fallback_of, status, due_at, created_at, status_note)
                values (:id, :job, :s, :stage, :purpose, :role, :ch, :dest, :body, :lk, :key, :manual, :po, :fb, 'QUEUED', :due, :now, :note)
                on conflict (logical_key) do nothing
                """).param("id", UUID.randomUUID()).param("job", r.jobId()).param("s", studentId)
                .param("stage", r.stage()).param("purpose", r.purpose().name()).param("role", role.name())
                .param("ch", ch.name()).param("dest", dest).param("body", body).param("lk", linkKind)
                .param("key", r.groupKey() + ":" + role + ":" + ch).param("manual", r.manual()).param("po", r.pauseOverride())
                .param("fb", fallbackOf).param("due", Db.ts(r.dueAt())).param("now", Db.ts(clock.now())).param("note", note)
                .update();
    }

    private void insertSkipped(IntentRequest r, Role role, Policy p, String note, String body) {
        Channel ch = Channel.valueOf(p.channelOrder().get(role.name()).get(0));
        jdbc.sql("""
                insert into notification(id, job_id, student_id, stage, purpose, recipient_role, channel, destination,
                    rendered_body, logical_key, manual, status, due_at, created_at, status_note)
                values (:id, :job, :s, :stage, :purpose, :role, :ch, '', :body, :key, :manual, 'SKIPPED', :due, :now, :note)
                on conflict (logical_key) do nothing
                """).param("id", UUID.randomUUID()).param("job", r.jobId()).param("s", r.student().id())
                .param("stage", r.stage()).param("purpose", r.purpose().name()).param("role", role.name()).param("ch", ch.name())
                .param("body", body).param("key", r.groupKey() + ":" + role + ":" + ch).param("manual", r.manual())
                .param("due", Db.ts(r.dueAt())).param("now", Db.ts(clock.now())).param("note", note).update();
    }

    /** Cancel not-yet-sent intents of a stage (stage advanced / obsolete). In-flight sends are not touched. */
    @Transactional(propagation = Propagation.MANDATORY)
    public int cancelUnsentForStage(UUID studentId, String stage, String reason) {
        return jdbc.sql("""
                update notification set status = 'CANCELLED', status_note = :r, lease_owner = null, lease_until = null
                where student_id = :s and stage = :stage and status in ('QUEUED','DEFERRED','RETRYABLE_FAILURE')
                """).param("r", reason).param("s", studentId).param("stage", stage).update();
    }
}
