package com.studentonboarding;

import com.studentonboarding.common.Db;
import com.studentonboarding.notify.Channel;
import com.studentonboarding.notify.MockProvider;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import static org.assertj.core.api.Assertions.assertThat;

class DeliveryIT extends IntegrationTestBase {
    @Autowired MockProvider mockProvider;

    private void rule(String destination, String channel, String mode, Integer count) {
        jdbc.sql("insert into mock_failure_rule(id, destination, channel, mode, remaining, created_at) values (:id, :d, :c, :m, :r, now())")
                .param("id", UUID.randomUUID()).param("d", destination).param("c", channel).param("m", mode).param("r", count).update();
    }

    private Map<String, Object> parentWhatsapp(String purpose) {
        return notifications("STU-1001", purpose).stream()
                .filter(n -> "PARENT".equals(n.get("recipient_role")) && "WHATSAPP".equals(n.get("channel"))).findFirst().orElseThrow();
    }

    private List<Map<String, Object>> attempts(Object notificationId) {
        return jdbc.sql("select * from notification_attempt where notification_id = :id order by attempt_no").param("id", notificationId).query().listOfRows();
    }

    @Test
    void A18_manualResendIsAuditedAndChangesNoCounters() throws Exception {
        setClock(DAY + "T18:00");
        pay("STU-1001", "evt-1");
        worker.runDue();
        UUID id = studentId("STU-1001");
        var stageBefore = jdbc.sql("select stage, stage_entered_at from student where id = :id").param("id", id).query().singleRow();
        String req = UUID.randomUUID().toString();
        Resp r = adminPost("/api/admin/students/" + id + "/resend", Map.of("reason", "parent asked again", "requestId", req));
        assertThat(r.status()).isEqualTo(200);
        assertThat(r.body().get("created")).isEqualTo(2);
        assertThat(adminPost("/api/admin/students/" + id + "/resend", Map.of("reason", "double click", "requestId", req)).body().get("created")).isEqualTo(0);
        assertThat(adminPost("/api/admin/students/" + id + "/resend", Map.of("requestId", UUID.randomUUID().toString())).status()).isEqualTo(400);
        worker.runDue();
        var manual = notifications("STU-1001", "MANUAL_FORM_RESEND");
        assertThat(manual).hasSize(2).allSatisfy(n -> {
            assertThat(n.get("manual")).isEqualTo(true);
            assertThat(n.get("status")).isEqualTo("DELIVERED");
        });
        assertThat(jdbc.sql("select stage, stage_entered_at from student where id = :id").param("id", id).query().singleRow()).isEqualTo(stageBefore);
        // The automatic chain is untouched: still waiting for reminder round 1 at 08:00.
        assertThat(jobs("STU-1001")).filteredOn(j -> "PENDING".equals(j.get("status")))
                .singleElement().satisfies(j -> assertThat(j.get("round")).isEqualTo(1));
        assertThat(count("select count(*) from audit_log where action = 'RESEND' and reason = 'parent asked again'")).isEqualTo(1);

        // Quiet hours apply to manual resends; paused requires an explicit override.
        setClock(DAY + "T21:00");
        Resp night = adminPost("/api/admin/students/" + id + "/resend", Map.of("reason", "late call", "requestId", UUID.randomUUID().toString()));
        assertThat(night.body().get("deferredByQuietHours")).isEqualTo(true);
        adminPost("/api/admin/students/" + id + "/pause", Map.of("reason", "hold"));
        assertThat(adminPost("/api/admin/students/" + id + "/resend", Map.of("reason", "x", "requestId", UUID.randomUUID().toString())).body().get("error"))
                .isEqualTo("PAUSED_OVERRIDE_REQUIRED");
        assertThat(adminPost("/api/admin/students/" + id + "/resend", Map.of("reason", "x", "requestId", UUID.randomUUID().toString(), "overridePause", true)).status())
                .isEqualTo(200);
        // Obsolete steps are never resent.
        adminPost("/api/admin/students/" + id + "/resume", Map.of("reason", "ok"));
        enrollAndActivate();
        assertThat(adminPost("/api/admin/students/" + id + "/resend", Map.of("reason", "x", "requestId", UUID.randomUUID().toString())).body().get("error"))
                .isEqualTo("NOTHING_TO_RESEND");
    }

    private void enrollAndActivate() throws Exception {
        setClock("2026-03-11T09:00");
        submitForm(parentToken("STU-1001"), null);
        String t = loginToken("aarav");
        answer(t, "Q1", "NO");
        answer(t, "Q4", "HEALTH");
        assertThat(stage("STU-1001")).isEqualTo("ACTIVE");
    }

    @Test
    void A19_transientFailuresRetryWithBackoffThenSucceedOnce() throws Exception {
        setClock("2026-03-11T10:00");
        rule("+919900000101", "WHATSAPP", "TRANSIENT", 2);
        pay("STU-1001", "evt-1");
        worker.runDue();
        var n = parentWhatsapp("FORM_INVITE");
        assertThat(n.get("status")).isEqualTo("RETRYABLE_FAILURE");
        assertThat(inst(n.get("due_at"))).isEqualTo(ist("2026-03-11T10:01"));
        advanceTo("2026-03-11T10:01");
        n = parentWhatsapp("FORM_INVITE");
        assertThat(n.get("status")).isEqualTo("RETRYABLE_FAILURE");
        assertThat(inst(n.get("due_at"))).isEqualTo(ist("2026-03-11T10:06"));
        advanceTo("2026-03-11T10:06");
        n = parentWhatsapp("FORM_INVITE");
        assertThat(n.get("status")).isEqualTo("DELIVERED");
        assertThat(n.get("attempts")).isEqualTo(3);
        assertThat(attempts(n.get("id"))).extracting(a -> a.get("result")).containsExactly("TRANSIENT_FAILURE", "TRANSIENT_FAILURE", "ACCEPTED");
        assertThat(count("select count(*) from mock_provider_message where idempotency_key = :k", "k", n.get("logical_key"))).isEqualTo(1);
        assertThat(count("select count(*) from attention_item")).isZero();
    }

    @Test
    void retriesExhaustedBecomePermanentWithFallback() throws Exception {
        setClock("2026-03-11T10:00");
        rule("+919900000101", "WHATSAPP", "TRANSIENT", null);
        pay("STU-1001", "evt-1");
        advanceTo("2026-03-11T11:00");
        var n = parentWhatsapp("FORM_INVITE");
        assertThat(n.get("status")).isEqualTo("PERMANENT_FAILURE");
        assertThat(n.get("attempts")).isEqualTo(4);   // initial + 3 retries (1, 5, 15 min)
        assertThat(count("select count(*) from attention_item where type = 'SEND_FAILED'")).isEqualTo(1);
        assertThat(notifications("STU-1001", "FORM_INVITE")).filteredOn(x -> "PARENT".equals(x.get("recipient_role")) && "SMS".equals(x.get("channel")))
                .singleElement().satisfies(x -> assertThat(x.get("status")).isEqualTo("DELIVERED"));
    }

    @Test
    void A20_invalidNumberAndBouncedEmailOpenAttentionWithSensibleFallback() throws Exception {
        setClock("2026-03-11T10:00");
        // Kabir's parent: malformed phone and an email that hard-bounces (seeded scenario).
        pay("STU-1005", "evt-k");
        worker.runDue();
        var kabir = notifications("STU-1005", "FORM_INVITE");
        assertThat(kabir).filteredOn(n -> "PARENT".equals(n.get("recipient_role"))).extracting(n -> n.get("channel") + ":" + n.get("status"))
                .containsExactlyInAnyOrder("WHATSAPP:PERMANENT_FAILURE", "EMAIL:PERMANENT_FAILURE");
        assertThat(kabir).filteredOn(n -> "CRO".equals(n.get("recipient_role"))).singleElement()
                .satisfies(n -> assertThat(n.get("status")).isEqualTo("DELIVERED"));   // never substitutes another person
        assertThat(count("select count(*) from attention_item where type = 'INVALID_PHONE' and resolved_at is null")).isEqualTo(1);
        assertThat(count("select count(*) from attention_item where type = 'EMAIL_BOUNCED' and resolved_at is null")).isEqualTo(1);
        assertThat(kabir).noneMatch(n -> "SMS".equals(n.get("channel")) && "PARENT".equals(n.get("recipient_role")));

        // Number valid but not on WhatsApp -> SMS fallback to the same person; email not sent twice.
        rule("+919900000101", "WHATSAPP", "INVALID_DESTINATION", null);
        pay("STU-1001", "evt-a");
        worker.runDue();
        var aarav = notifications("STU-1001", "FORM_INVITE").stream().filter(n -> "PARENT".equals(n.get("recipient_role"))).toList();
        assertThat(aarav).extracting(n -> n.get("channel") + ":" + n.get("status"))
                .containsExactlyInAnyOrder("WHATSAPP:PERMANENT_FAILURE", "SMS:DELIVERED", "EMAIL:DELIVERED");
        assertThat(aarav).filteredOn(n -> "SMS".equals(n.get("channel"))).singleElement()
                .satisfies(n -> assertThat(n.get("fallback_of")).isNotNull());

        // Resolving keeps history.
        UUID item = jdbc.sql("select id from attention_item where type = 'INVALID_PHONE' limit 1").query(UUID.class).single();
        assertThat(adminPost("/api/admin/attention/" + item + "/resolve", Map.of("reason", "CRO called, number corrected")).status()).isEqualTo(200);
        assertThat(adminPost("/api/admin/attention/" + item + "/resolve", Map.of("reason", "again")).status()).isEqualTo(409);
        assertThat(count("select count(*) from attention_item where id = :id and resolved_at is not null", "id", item)).isEqualTo(1);
    }

    @Test
    void A22_crashAfterProviderAcceptanceReconcilesToOriginalReceipt() throws Exception {
        setClock("2026-03-11T10:00");
        // (a) provider accepts, then our call times out.
        rule("+919900000101", "WHATSAPP", "TIMEOUT_AFTER_ACCEPT", 1);
        pay("STU-1001", "evt-1");
        worker.runDue();
        var n = parentWhatsapp("FORM_INVITE");
        assertThat(n.get("status")).isEqualTo("DELIVERED");
        assertThat(attempts(n.get("id"))).extracting(a -> a.get("result")).containsExactly("UNKNOWN", "RECONCILED");
        String receipt = jdbc.sql("select provider_message_id from mock_provider_message where idempotency_key = :k").param("k", n.get("logical_key")).query(String.class).single();
        assertThat(n.get("provider_message_id")).isEqualTo(receipt);
        assertThat(count("select count(*) from mock_provider_message where idempotency_key = :k", "k", n.get("logical_key"))).isEqualTo(1);

        // (b) process dies after the provider accepted but before our status commit: row stuck in SENDING.
        pay("STU-1002", "evt-2");
        var diya = notifications("STU-1002", "FORM_INVITE").get(0);
        String key = (String) diya.get("logical_key");
        var original = mockProvider.send(key, Channel.valueOf((String) diya.get("channel")), (String) diya.get("destination"), "body");
        jdbc.sql("update notification set status = 'SENDING', attempts = 1, lease_owner = 'dead-worker', lease_until = :past where id = :id")
                .param("past", Db.ts(Instant.now().minusSeconds(120))).param("id", diya.get("id")).update();
        worker.runDue();
        var after = jdbc.sql("select status, provider_message_id from notification where id = :id").param("id", diya.get("id")).query().singleRow();
        assertThat(after.get("status")).isEqualTo("DELIVERED");
        assertThat(after.get("provider_message_id")).isEqualTo(original.providerMessageId());
        assertThat(count("select count(*) from mock_provider_message where idempotency_key = :k", "k", key)).isEqualTo(1);
    }

    @Test
    void A23_twoWorkersNeverDeliverTheSameMessageTwiceAndLeasesRecover() throws Exception {
        setClock("2026-03-11T10:00");
        for (String code : List.of("STU-1001", "STU-1002", "STU-1003", "STU-1004", "STU-1006")) pay(code, "evt-" + code);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        List<Callable<Object>> calls = new ArrayList<>();
        calls.add(() -> worker.runDue("worker-A"));
        calls.add(() -> worker.runDue("worker-B"));
        for (var f : pool.invokeAll(calls)) f.get();
        pool.shutdown();
        long intents = count("select count(*) from notification");
        assertThat(intents).isEqualTo(15);
        assertThat(count("select count(*) from notification where status = 'DELIVERED'")).isEqualTo(15);
        assertThat(providerMessages()).isEqualTo(15);
        assertThat(count("select count(*) from notification_attempt where result = 'ACCEPTED'")).isEqualTo(15);

        // A job leased by a crashed worker is recovered and executed exactly once.
        advanceTo("2026-03-11T13:59");
        clock.advanceTo(ist("2026-03-11T14:00"));
        UUID r1 = jdbc.sql("select id from scheduled_job where kind = 'ROUND' and round = 1 and student_id = :s").param("s", studentId("STU-1001")).query(UUID.class).single();
        jdbc.sql("update scheduled_job set status = 'RUNNING', lease_owner = 'dead', lease_until = :past where id = :id")
                .param("past", Db.ts(Instant.now().minusSeconds(5))).param("id", r1).update();
        var summary = worker.runDue("worker-C");
        assertThat(summary.leasesRecovered()).isGreaterThanOrEqualTo(1);
        assertThat(notifications("STU-1001", "FORM_REMINDER")).hasSize(3);
        worker.runDue("worker-A");
        assertThat(notifications("STU-1001", "FORM_REMINDER")).hasSize(3);
    }
}
