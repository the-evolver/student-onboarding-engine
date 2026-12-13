package com.studentonboarding.notify;

import com.studentonboarding.common.AppClock;
import com.studentonboarding.common.AppProperties;
import com.studentonboarding.common.AttentionService;
import com.studentonboarding.common.Db;
import com.studentonboarding.lifecycle.Contacts;
import com.studentonboarding.lifecycle.StudentRepository;
import com.studentonboarding.lifecycle.StudentRow;
import com.studentonboarding.notify.MessagingProvider.ProviderException;
import com.studentonboarding.notify.MessagingProvider.Receipt;
import com.studentonboarding.parent.TokenService;
import com.studentonboarding.policy.Policy;
import com.studentonboarding.policy.PolicyService;
import com.studentonboarding.policy.QuietHours;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Delivers one claimed notification:
 *  1. reconcile an ambiguous previous attempt (UNKNOWN / lease-expired SENDING) via provider lookup;
 *  2. pre-send transaction under the student row lock: recheck stage, pause and quiet hours, then
 *     mark SENDING and record the attempt. After this commit the send is "in flight" and cannot be
 *     recalled by a later lifecycle change - that is the documented boundary;
 *  3. provider call outside any transaction (idempotency key = logical key);
 *  4. outcome transaction: ACCEPTED / retry with backoff / permanent failure + fallback + attention / UNKNOWN.
 */
@Service
public class DeliveryService {
    private static final Logger log = LoggerFactory.getLogger(DeliveryService.class);
    private static final Set<String> TERMINAL = Set.of("ACCEPTED", "DELIVERED", "PERMANENT_FAILURE", "CANCELLED", "SKIPPED");
    private static final int MAX_UNKNOWN_RESENDS = 3;

    private final JdbcClient jdbc;
    private final AppClock clock;
    private final MessagingProvider provider;
    private final StudentRepository students;
    private final PolicyService policy;
    private final TokenService tokens;
    private final NotificationService notifications;
    private final AttentionService attention;
    private final TransactionTemplate tx;
    private final String baseUrl;
    private final int leaseSeconds;

    public DeliveryService(JdbcClient jdbc, AppClock clock, MessagingProvider provider, StudentRepository students,
                           PolicyService policy, TokenService tokens, NotificationService notifications,
                           AttentionService attention, PlatformTransactionManager tm, AppProperties props) {
        this.jdbc = jdbc;
        this.clock = clock;
        this.provider = provider;
        this.students = students;
        this.policy = policy;
        this.tokens = tokens;
        this.notifications = notifications;
        this.attention = attention;
        this.tx = new TransactionTemplate(tm);
        this.baseUrl = props.publicBaseUrl();
        this.leaseSeconds = props.worker().leaseSeconds();
    }

    private record PreSend(int attemptNo, String body) {}

    public void deliver(UUID notificationId, String owner) {
        NotificationRow n = load(notificationId);
        if (n == null || !owner.equals(n.leaseOwner())) return;

        // 1. Reconcile: a previous attempt may have reached the provider before we recorded the outcome.
        if ("UNKNOWN".equals(n.status()) || "SENDING".equals(n.status())) {
            Optional<Receipt> existing = provider.lookup(n.logicalKey());
            if (existing.isPresent()) {
                tx.executeWithoutResult(s -> {
                    int attemptNo = n.attempts() + 1;
                    recordAttempt(n.id(), attemptNo, "RECONCILED", null, existing.get().providerMessageId());
                    applyReceipt(n, existing.get(), attemptNo);
                });
                return;
            }
            if (n.attempts() >= MAX_UNKNOWN_RESENDS + 1) {
                tx.executeWithoutResult(s -> {
                    markPermanent(n, "UNKNOWN_UNRESOLVED", "Delivery outcome unknown and provider has no record after retries");
                    attention.open(n.studentId(), AttentionService.DELIVERY_UNKNOWN, n.id().toString(),
                            Map.of("channel", n.channel(), "destination", n.destination(), "purpose", n.purpose()));
                });
                return;
            }
            // Provider has no record of the key -> it never accepted the message; safe to send.
        }

        // 2. Pre-send recheck under the student lock.
        PreSend pre = tx.execute(s -> preSend(notificationId, owner));
        if (pre == null) return;

        // 3. Provider call (outside DB transaction).
        try {
            Receipt r = provider.send(n.logicalKey(), n.channel(), n.destination(), pre.body());
            tx.executeWithoutResult(s -> {
                updateAttempt(n.id(), pre.attemptNo(), "ACCEPTED", null, r.providerMessageId());
                applyReceipt(n, r, pre.attemptNo());
            });
        } catch (ProviderException e) {
            tx.executeWithoutResult(s -> onFailure(n, pre.attemptNo(), e.kind(), e.code(), e.getMessage()));
        } catch (RuntimeException e) {
            log.warn("Provider call failed unexpectedly for notification {}", n.id(), e);
            tx.executeWithoutResult(s -> onFailure(n, pre.attemptNo(), ProviderException.Kind.TIMEOUT, "UNEXPECTED", "Unexpected provider error"));
        }
    }

    private PreSend preSend(UUID id, String owner) {
        NotificationRow n0 = load(id);
        StudentRow st = students.lock(n0.studentId());
        NotificationRow n = jdbc.sql("select " + NotificationRow.COLS + " from notification where id = :id for update")
                .param("id", id).query(NotificationRow.MAPPER).single();
        if (!owner.equals(n.leaseOwner()) || TERMINAL.contains(n.status())) return null;
        Instant now = clock.now();

        if (!st.stage().name().equals(n.stage())) {
            setStatus(n.id(), "CANCELLED", null, "Cancelled before send: student moved to " + st.stage());
            return null;
        }
        if (st.paused() && !n.pauseOverride()) {
            release(n.id(), "Held: student is paused");
            return null;
        }
        QuietHours q = policy.current().policy().quietHours();
        if (!q.isAllowed(now)) {
            setStatus(n.id(), "DEFERRED", q.nextAllowed(now), "Deferred by quiet hours");
            return null;
        }
        String body = n.renderedBody();
        if ("ONBOARDING_LINK".equals(n.linkKind())) {
            tokens.ensureLiveToken(st.id());  // rotate if expired, so delayed sends always carry the current link
            body = body.replace(NotificationService.LINK_MARKER, tokens.currentLink(st.id()).orElse("(link unavailable)"));
        }
        if (body.contains(NotificationService.APK_MARKER)) {
            body = body.replace(NotificationService.APK_MARKER, baseUrl + "/apk/" + st.apkCode());
        }
        int attemptNo = n.attempts() + 1;
        jdbc.sql("""
                update notification set status = 'SENDING', attempts = :a, lease_until = :lease, status_note = null
                where id = :id
                """).param("a", attemptNo).param("lease", Db.ts(Instant.now().plusSeconds(leaseSeconds))).param("id", n.id()).update();
        recordAttempt(n.id(), attemptNo, "IN_FLIGHT", null, null);
        return new PreSend(attemptNo, body);
    }

    /** Polls the provider for delivery receipts of ACCEPTED messages (mock confirms on lookup). */
    public boolean pollReceipt(UUID notificationId) {
        NotificationRow n = load(notificationId);
        if (n == null || !"ACCEPTED".equals(n.status())) return false;
        Optional<Receipt> r = provider.lookup(n.logicalKey());
        if (r.isEmpty() || !(r.get().delivered() || r.get().bounced())) return false;
        tx.executeWithoutResult(s -> applyReceipt(n, r.get(), n.attempts()));
        return true;
    }

    private void applyReceipt(NotificationRow n, Receipt r, int attemptNo) {
        Instant now = clock.now();
        if (r.bounced()) {
            jdbc.sql("update notification set provider_message_id = :pid, sent_at = coalesce(sent_at, :now) where id = :id")
                    .param("pid", r.providerMessageId()).param("now", Db.ts(now)).param("id", n.id()).update();
            recordAttempt(n.id(), attemptNo + 1, "BOUNCED", "HARD_BOUNCE", r.providerMessageId());
            markPermanent(n, "HARD_BOUNCE", "Email hard-bounced");
            openContactIssue(n, AttentionService.EMAIL_BOUNCED, "HARD_BOUNCE", fallback(n, false));
            return;
        }
        jdbc.sql("""
                update notification set status = :st, provider_message_id = :pid, sent_at = coalesce(sent_at, :now),
                    delivered_at = :del, lease_owner = null, lease_until = null, last_error = null, worker_errors = 0
                where id = :id
                """).param("st", r.delivered() ? "DELIVERED" : "ACCEPTED").param("pid", r.providerMessageId())
                .param("now", Db.ts(now)).param("del", Db.ts(r.delivered() ? (r.deliveredAt() == null ? now : r.deliveredAt()) : null))
                .param("id", n.id()).update();
    }

    private void onFailure(NotificationRow n, int attemptNo, ProviderException.Kind kind, String code, String message) {
        updateAttempt(n.id(), attemptNo, kind == ProviderException.Kind.TIMEOUT ? "UNKNOWN" : kind + "_FAILURE", code, null);
        Policy p = policy.current().policy();
        Instant now = clock.now();
        switch (kind) {
            case TIMEOUT -> jdbc.sql("""
                    update notification set status = 'UNKNOWN', due_at = :now, last_error = :e, lease_owner = null, lease_until = null, worker_errors = 0,
                        status_note = 'Outcome unknown (timeout); will reconcile with provider before any resend' where id = :id
                    """).param("now", Db.ts(now)).param("e", code + ": " + message).param("id", n.id()).update();
            case TRANSIENT -> {
                List<Integer> backoff = p.retryBackoffMinutes();
                if (attemptNo <= backoff.size()) {
                    Instant due = p.quietHours().nextAllowed(now.plus(Duration.ofMinutes(backoff.get(attemptNo - 1))));
                    jdbc.sql("""
                            update notification set status = 'RETRYABLE_FAILURE', due_at = :due, last_error = :e,
                                lease_owner = null, lease_until = null, worker_errors = 0, status_note = :note where id = :id
                            """).param("due", Db.ts(due)).param("e", code + ": " + message)
                            .param("note", "Retry " + attemptNo + " of " + backoff.size() + " scheduled").param("id", n.id()).update();
                } else {
                    markPermanent(n, "RETRIES_EXHAUSTED", code + ": " + message);
                    openContactIssue(n, AttentionService.SEND_FAILED, "RETRIES_EXHAUSTED", fallback(n, false));
                }
            }
            case PERMANENT -> {
                markPermanent(n, code, message);
                openContactIssue(n, n.channel() == Channel.EMAIL ? AttentionService.INVALID_EMAIL : AttentionService.INVALID_PHONE,
                        code, fallback(n, "INVALID_NUMBER".equals(code)));
            }
        }
    }

    /**
     * Next channel in the recipient's policy order that this round has not used yet and that has a
     * destination for the SAME person. Never substitutes another person's contact. If the number itself is
     * malformed (INVALID_NUMBER), other channels using that same number are pointless and skipped.
     */
    private String fallback(NotificationRow n, boolean destinationInvalid) {
        Policy p = policy.current().policy();
        Contacts c = students.contacts(n.studentId());
        String prefix = n.groupKey().replace("%", "\\%") + ":" + n.role() + ":%";
        List<String> used = jdbc.sql("select channel from notification where logical_key like :prefix")
                .param("prefix", prefix).query(String.class).list();
        List<String> malformed = new java.util.ArrayList<>(jdbc.sql(
                "select destination from notification where logical_key like :prefix and last_error like 'INVALID_NUMBER%'")
                .param("prefix", prefix).query(String.class).list());
        if (destinationInvalid) malformed.add(n.destination());
        for (String name : p.channelOrder().get(n.role().name())) {
            Channel ch = Channel.valueOf(name);
            if (used.contains(name)) continue;
            String dest = NotificationService.destination(c, n.role(), ch);
            if (dest == null || malformed.stream().anyMatch(dest::equalsIgnoreCase)) continue;
            notifications.insertFallback(n, ch, dest);
            return "Fallback " + ch + " intent created";
        }
        return "No fallback: every other channel for this recipient was already used in this round or has no destination";
    }

    private void openContactIssue(NotificationRow n, String type, String code, String fallbackNote) {
        Map<String, Object> d = new LinkedHashMap<>();
        d.put("notificationId", n.id().toString());
        d.put("purpose", n.purpose().name());
        d.put("recipient", n.role().name());
        d.put("channel", n.channel().name());
        d.put("destination", n.destination());
        d.put("errorCode", code);
        d.put("fallback", fallbackNote);
        attention.open(n.studentId(), type, n.role() + ":" + n.channel() + ":" + n.destination(), d);
        jdbc.sql("update notification set status_note = :note where id = :id").param("note", fallbackNote).param("id", n.id()).update();
    }

    private void markPermanent(NotificationRow n, String code, String message) {
        jdbc.sql("""
                update notification set status = 'PERMANENT_FAILURE', last_error = :e, lease_owner = null, lease_until = null
                where id = :id
                """).param("e", code + ": " + message).param("id", n.id()).update();
    }

    private void setStatus(UUID id, String status, Instant due, String note) {
        jdbc.sql("""
                update notification set status = :st, due_at = coalesce(:due, due_at), status_note = :note,
                    lease_owner = null, lease_until = null where id = :id
                """).param("st", status).param("due", Db.ts(due)).param("note", note).param("id", id).update();
    }

    private void release(UUID id, String note) {
        jdbc.sql("update notification set lease_owner = null, lease_until = null, worker_errors = 0, status_note = :note where id = :id")
                .param("note", note).param("id", id).update();
    }

    private void recordAttempt(UUID id, int attemptNo, String result, String error, String ref) {
        jdbc.sql("""
                insert into notification_attempt(notification_id, attempt_no, attempted_at, result, error_code, provider_reference)
                values (:id, :no, :at, :r, :e, :ref)
                on conflict (notification_id, attempt_no) do update set result = excluded.result,
                    error_code = excluded.error_code, provider_reference = excluded.provider_reference
                """).param("id", id).param("no", attemptNo).param("at", Db.ts(clock.now())).param("r", result)
                .param("e", error).param("ref", ref).update();
        jdbc.sql("update notification set attempts = greatest(attempts, :no) where id = :id").param("no", attemptNo).param("id", id).update();
    }

    private void updateAttempt(UUID id, int attemptNo, String result, String error, String ref) {
        recordAttempt(id, attemptNo, result, error, ref);
    }

    private NotificationRow load(UUID id) {
        return jdbc.sql("select " + NotificationRow.COLS + " from notification where id = :id")
                .param("id", id).query(NotificationRow.MAPPER).optional().orElse(null);
    }
}
