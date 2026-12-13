package com.studentonboarding.demo;

import com.studentonboarding.admin.ProspectService;

import com.studentonboarding.common.ApiException;
import com.studentonboarding.common.AppClock;
import com.studentonboarding.common.AuditService;
import com.studentonboarding.common.Db;
import com.studentonboarding.enrollment.PaymentWebhookController;
import com.studentonboarding.enrollment.WebhookSigner;
import com.studentonboarding.scheduler.Worker;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.Authentication;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

/** Demo-only tools (404 when app.demo.enabled=false). Admin session required like all /api/admin routes. */
@RestController
@RequestMapping("/api/admin/demo")
public class DemoController {
    private static final Pattern LINK = Pattern.compile("(/onboard/)[A-Za-z0-9_-]+");
    private static final Set<String> MODES = Set.of("TRANSIENT", "INVALID_DESTINATION", "BOUNCE", "TIMEOUT_AFTER_ACCEPT");

    public record ConfirmRequest(String confirm) {}
    public record AdvanceRequest(Long minutes, String to, Boolean step) {}
    public record PaymentRequest(String enrollmentCode, String eventId, String paymentId, String status, String programKey) {}
    public record FailureRule(String destination, String channel, String mode, Integer count) {}
    public record RevealRequest(String idempotencyKey) {}
    public record WorkerRequest(boolean enabled) {}
    public record ProspectRequest(String name, String parentName, String parentPhone, String parentEmail, UUID croId, UUID existingParentId, String loginId) {}

    private final AppClock clock;
    private final DemoService demo;
    private final Worker worker;
    private final JdbcClient jdbc;
    private final WebhookSigner signer;
    private final PaymentWebhookController webhook;
    private final ObjectMapper json;
    private final AuditService audit;
    private final DemoSeeder seeder;
    private final PasswordEncoder encoder;
    private final ProspectService prospects;

    public DemoController(AppClock clock, DemoService demo, Worker worker, JdbcClient jdbc, WebhookSigner signer,
                          PaymentWebhookController webhook, ObjectMapper json, AuditService audit, DemoSeeder seeder,
                          PasswordEncoder encoder, ProspectService prospects) {
        this.prospects = prospects;
        this.clock = clock;
        this.demo = demo;
        this.worker = worker;
        this.jdbc = jdbc;
        this.signer = signer;
        this.webhook = webhook;
        this.json = json;
        this.audit = audit;
        this.seeder = seeder;
        this.encoder = encoder;
    }

    private void requireDemo() {
        if (!clock.isDemo()) throw ApiException.notFound("Not found");
    }

    @GetMapping("/state")
    public Map<String, Object> state() {
        requireDemo();
        Map<String, Object> m = new LinkedHashMap<>(demo.clockState());
        m.put("studentPassword", DemoSeeder.DEMO_STUDENT_PASSWORD);
        m.put("students", jdbc.sql("select s.id, s.enrollment_code, s.name, s.login_id, s.stage from student s order by enrollment_code")
                .query((rs, n) -> Map.of("id", rs.getObject("id"), "enrollmentCode", rs.getString("enrollment_code"),
                        "name", rs.getString("name"), "loginId", rs.getString("login_id"), "stage", rs.getString("stage"))).list());
        m.put("failureRules", jdbc.sql("select id, destination, coalesce(channel, 'ANY') channel, mode, remaining from mock_failure_rule order by created_at")
                .query((rs, n) -> {
                    Map<String, Object> r = new LinkedHashMap<>();
                    r.put("id", rs.getObject("id"));
                    r.put("destination", rs.getString("destination"));
                    r.put("channel", rs.getString("channel"));
                    r.put("mode", rs.getString("mode"));
                    r.put("remaining", rs.getObject("remaining"));
                    return r;
                }).list());
        return m;
    }

    @PostMapping("/reset")
    public Map<String, Object> reset(@RequestBody ConfirmRequest r, Authentication auth) {
        requireDemo();
        if (r == null || !"RESET".equals(r.confirm())) throw ApiException.badRequest("CONFIRMATION_REQUIRED", "Send {\"confirm\":\"RESET\"}");
        demo.reset(auth.getName());
        clock.reload();
        return demo.clockState();
    }

    @PostMapping("/clock/advance")
    public Map<String, Object> advance(@RequestBody AdvanceRequest r, Authentication auth) {
        requireDemo();
        return demo.advance(r.minutes(), r.to(), r.step() == null || r.step(), auth.getName());
    }

    @PostMapping("/run-due")
    public Map<String, Object> runDue() {
        requireDemo();
        return Map.of("processed", worker.runDue(), "now", clock.now());
    }

    @PostMapping("/worker")
    public Map<String, Object> worker(@RequestBody WorkerRequest r, Authentication auth) {
        requireDemo();
        worker.setEnabled(r.enabled());
        audit.record(auth.getName(), r.enabled() ? "WORKER_ENABLED" : "WORKER_DISABLED", null, null, null);
        return Map.of("workerEnabled", worker.isEnabled());
    }

    /** Builds a gateway-style payload, signs it with the demo secret and calls the real webhook handler. */
    @PostMapping("/payment")
    public Map<String, Object> payment(@RequestBody PaymentRequest r, Authentication auth) throws Exception {
        requireDemo();
        String eventId = r.eventId() == null || r.eventId().isBlank() ? "evt_" + UUID.randomUUID().toString().substring(0, 12) : r.eventId();
        String status = r.status() == null ? "SUCCEEDED" : r.status();
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("eventId", eventId);
        payload.put("type", "SUCCEEDED".equals(status) ? "payment.succeeded" : "payment.failed");
        payload.put("paymentId", r.paymentId() == null || r.paymentId().isBlank() ? "pay_" + (r.enrollmentCode() == null ? "x" : r.enrollmentCode()) : r.paymentId());
        payload.put("status", status);
        payload.put("enrollmentCode", r.enrollmentCode());
        if (r.programKey() != null) payload.put("programKey", r.programKey());
        byte[] raw = json.writeValueAsBytes(payload);
        var result = webhook.payment(raw, signer.sign(raw));
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("eventId", eventId);
        m.put("result", result);
        return m;
    }

    @PostMapping("/provider-failure")
    public Map<String, Object> addFailure(@RequestBody FailureRule r, Authentication auth) {
        requireDemo();
        if (r.destination() == null || r.destination().isBlank()) throw ApiException.badRequest("MALFORMED_REQUEST", "destination is required ('*' for all)");
        if (!MODES.contains(r.mode())) throw ApiException.badRequest("MALFORMED_REQUEST", "mode must be one of " + MODES);
        if (r.channel() != null && !r.channel().isBlank() && !Set.of("SMS", "WHATSAPP", "EMAIL").contains(r.channel())) {
            throw ApiException.badRequest("MALFORMED_REQUEST", "channel must be SMS, WHATSAPP or EMAIL");
        }
        UUID id = UUID.randomUUID();
        jdbc.sql("insert into mock_failure_rule(id, destination, channel, mode, remaining, created_at) values (:id, :d, :c, :m, :r, :now)")
                .param("id", id).param("d", r.destination().trim()).param("c", r.channel() == null || r.channel().isBlank() ? null : r.channel())
                .param("m", r.mode()).param("r", r.count()).param("now", Db.ts(clock.now())).update();
        audit.record(auth.getName(), "DEMO_FAILURE_RULE", null, null, Map.of("destination", r.destination(), "mode", r.mode()));
        return Map.of("id", id);
    }

    @DeleteMapping("/provider-failure/{id}")
    public Map<String, Object> deleteFailure(@PathVariable UUID id) {
        requireDemo();
        jdbc.sql("delete from mock_failure_rule where id = :id").param("id", id).update();
        return Map.of("deleted", true);
    }

    /** The mock vendor's view: what "left" the system. Links are redacted unless explicitly revealed. */
    @GetMapping("/outbox")
    public List<Map<String, Object>> outbox() {
        requireDemo();
        return jdbc.sql("""
                select m.idempotency_key, m.provider_message_id, m.channel, m.destination, m.body, m.status, m.accepted_at, m.delivered_at,
                       s.enrollment_code, n.recipient_role, n.purpose
                from mock_provider_message m left join notification n on n.logical_key = m.idempotency_key
                left join student s on s.id = n.student_id
                order by m.accepted_at desc, m.idempotency_key limit 300""")
                .query((rs, n) -> {
                    Map<String, Object> r = new LinkedHashMap<>();
                    r.put("idempotencyKey", rs.getString("idempotency_key"));
                    r.put("providerMessageId", rs.getString("provider_message_id"));
                    r.put("enrollmentCode", rs.getString("enrollment_code"));
                    r.put("recipientRole", rs.getString("recipient_role"));
                    r.put("purpose", rs.getString("purpose"));
                    r.put("channel", rs.getString("channel"));
                    r.put("destination", rs.getString("destination"));
                    r.put("body", LINK.matcher(rs.getString("body")).replaceAll("$1[redacted]"));
                    r.put("status", rs.getString("status"));
                    r.put("acceptedAt", Db.inst(rs, "accepted_at"));
                    r.put("deliveredAt", Db.inst(rs, "delivered_at"));
                    return r;
                }).list();
    }

    @PostMapping("/outbox/reveal")
    public Map<String, Object> reveal(@RequestBody RevealRequest r, Authentication auth) {
        requireDemo();
        String body = jdbc.sql("select body from mock_provider_message where idempotency_key = :k").param("k", r.idempotencyKey())
                .query(String.class).optional().orElseThrow(() -> ApiException.notFound("Unknown message"));
        audit.record(auth.getName(), "DEMO_REVEAL_MESSAGE", r.idempotencyKey(), "demo", null);
        return Map.of("body", body);
    }

    /** Add a synthetic prospect (optionally a sibling under an existing parent); demo password for convenience. */
    @PostMapping("/prospects")
    public Map<String, Object> prospect(@RequestBody ProspectRequest r, Authentication auth) {
        requireDemo();
        var parent = r.existingParentId() != null ? null : new ProspectService.ParentInput(r.parentName(), r.parentPhone(), r.parentEmail());
        return prospects.createProspect(new ProspectService.ProspectRequest(r.name(), r.loginId(), r.croId(), r.existingParentId(), parent),
                DemoSeeder.DEMO_STUDENT_PASSWORD, auth.getName());
    }
}
