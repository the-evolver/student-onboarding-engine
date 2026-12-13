package com.studentonboarding;

import com.studentonboarding.policy.Policy;
import com.studentonboarding.policy.PolicyService;
import com.studentonboarding.scheduler.JobProcessor;
import com.studentonboarding.scheduler.JobRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;

import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

class ReminderIT extends IntegrationTestBase {
    @Autowired PolicyService policy;
    @Autowired JobRepository jobRepo;
    @Autowired JobProcessor processor;

    private long reminderRounds(String code) {
        return notifications(code, "FORM_REMINDER").stream().map(n -> n.get("job_id")).distinct().count();
    }

    @Test
    void A05_eveningInvitationDefersReminderToNextMorningOnce() throws Exception {
        setClock(DAY + "T18:00");
        pay("STU-1001", "evt-1");
        worker.runDue();
        var r1 = jobs("STU-1001").stream().filter(j -> "ROUND".equals(j.get("kind")) && (int) j.get("round") == 1).findFirst().orElseThrow();
        assertThat(inst(r1.get("nominal_due_at"))).isEqualTo(ist(DAY + "T22:00"));
        assertThat(inst(r1.get("due_at"))).isEqualTo(ist("2026-03-11T08:00"));

        advanceTo(DAY + "T22:00");
        assertThat(reminderRounds("STU-1001")).isZero();
        advanceTo("2026-03-11T07:59");
        assertThat(reminderRounds("STU-1001")).isZero();
        advanceTo("2026-03-11T08:00");
        assertThat(reminderRounds("STU-1001")).isEqualTo(1);
        assertThat(notifications("STU-1001", "FORM_REMINDER")).extracting(n -> n.get("recipient_role") + ":" + n.get("channel"))
                .containsExactlyInAnyOrder("PARENT:WHATSAPP", "PARENT:EMAIL", "CRO:EMAIL");
        var r2 = jobs("STU-1001").stream().filter(j -> (int) j.get("round") == 2).findFirst().orElseThrow();
        assertThat(inst(r2.get("due_at"))).isEqualTo(ist("2026-03-11T12:00"));
    }

    @Test
    void A06_invitationAtExactlyTwentyHundredWaitsForIstMorning() throws Exception {
        setClock(DAY + "T20:00");
        pay("STU-1001", "evt-1");
        worker.runDue();
        assertThat(notifications("STU-1001")).isEmpty();
        var r0 = jobs("STU-1001").get(0);
        assertThat(inst(r0.get("due_at"))).isEqualTo(ist("2026-03-11T08:00"));
        advanceTo("2026-03-11T07:59");
        assertThat(notifications("STU-1001")).isEmpty();
        advanceTo("2026-03-11T08:00");
        assertThat(notifications("STU-1001", "FORM_INVITE")).hasSize(3);
        assertThat(notifications("STU-1001")).allSatisfy(n -> assertThat(inst(n.get("sent_at"))).isEqualTo(ist("2026-03-11T08:00")));
    }

    @Test
    void A07_threeRoundsThenOneEscalationAndParentCanStillSubmit() throws Exception {
        setClock(DAY + "T18:00");
        advanceTo("2026-03-11T08:00");
        pay("STU-1001", "evt-1");
        advanceTo("2026-03-14T12:00");
        assertThat(reminderRounds("STU-1001")).isEqualTo(3);
        assertThat(notifications("STU-1001", "ESCALATION")).hasSize(1);
        assertThat(count("select count(*) from attention_item where type = 'ESCALATED' and resolved_at is null")).isEqualTo(1);
        assertThat(count("select count(*) from scheduled_job where status = 'PENDING'")).isZero();
        String details = jdbc.sql("select details::text from attention_item where type = 'ESCALATED'").query(String.class).single();
        assertThat(details).contains("stageAgeHours").contains("reminderRoundsSent").contains("nextRecommendedAction").contains("contactProblems");
        advanceTo("2026-03-16T12:00");
        assertThat(reminderRounds("STU-1001")).isEqualTo(3);
        assertThat(submitForm(parentToken("STU-1001"), null).body().get("status")).isEqualTo("SUBMITTED");
        assertThat(stage("STU-1001")).isEqualTo("WAITING_FIRST_LOGIN");
        assertThat(count("select count(*) from attention_item where type = 'ESCALATED' and resolved_at is null")).isZero();
    }

    @Test
    void A12_formSubmittedBeforeQueuedReminderDispatchCancelsIt() throws Exception {
        setClock(DAY + "T18:00");
        pay("STU-1001", "evt-1");
        worker.runDue();
        clock.advanceTo(ist("2026-03-11T08:00"));
        // The reminder job dispatches (creates intents) but the delivery worker has not sent them yet.
        for (UUID id : jobRepo.claimDue("w-test", 10, Instant.now().plusSeconds(60))) processor.process(id, "w-test");
        assertThat(notifications("STU-1001", "FORM_REMINDER")).allSatisfy(n -> assertThat(n.get("status")).isEqualTo("QUEUED"));
        long sentBefore = providerMessages();
        submitForm(parentToken("STU-1001"), null);
        worker.runDue();
        assertThat(notifications("STU-1001", "FORM_REMINDER")).hasSize(3).allSatisfy(n -> assertThat(n.get("status")).isEqualTo("CANCELLED"));
        assertThat(count("select count(*) from mock_provider_message where idempotency_key like '%ROUND:1%'")).isZero();
        assertThat(providerMessages()).isEqualTo(sentBefore + 1); // only the APK invite to the parent
        // A pending (not yet dispatched) round job is cancelled too.
        assertThat(jobs("STU-1001").stream().filter(j -> "WAITING_PARENT_FORM".equals(j.get("stage")) && "PENDING".equals(j.get("status")))).isEmpty();
    }

    @Test
    void A17_pauseBlocksSendsAndResumeSendsOneOverdueRound() throws Exception {
        setClock(DAY + "T18:00");
        advanceTo("2026-03-11T08:00");
        pay("STU-1001", "evt-1");
        worker.runDue();
        setClock("2026-03-11T09:00");
        UUID id = studentId("STU-1001");
        assertThat(adminPost("/api/admin/students/" + id + "/pause", Map.of("reason", "family travelling")).status()).isEqualTo(200);
        long before = providerMessages();
        advanceTo("2026-03-12T19:00");
        assertThat(providerMessages()).isEqualTo(before);
        assertThat(reminderRounds("STU-1001")).isZero();
        setClock("2026-03-13T10:00");
        assertThat(adminPost("/api/admin/students/" + id + "/resume", Map.of("reason", "back home")).status()).isEqualTo(200);
        worker.runDue();
        assertThat(reminderRounds("STU-1001")).isEqualTo(1);
        var r2 = jobs("STU-1001").stream().filter(j -> (int) j.get("round") == 2).findFirst().orElseThrow();
        assertThat(inst(r2.get("due_at"))).isEqualTo(ist("2026-03-13T14:00"));
        assertThat(count("select count(*) from audit_log where action in ('PAUSE','RESUME')")).isEqualTo(2);
    }

    @Test
    void A24_policyChangesAffectPendingWorkButNotHistory() throws Exception {
        setClock(DAY + "T18:00");
        advanceTo("2026-03-11T08:00");
        pay("STU-1001", "evt-1");
        worker.runDue();
        String inviteBody = (String) notifications("STU-1001", "FORM_INVITE").get(0).get("rendered_body");

        Policy p = policy.current().policy();
        Map<String, String> templates = new HashMap<>(p.templates());
        templates.put("FORM_REMINDER.PARENT", "NEW TEMPLATE for {{studentFirstName}}: {{link}}");
        Policy changed = new Policy(p.timezone(), "10:00", "18:00", 60, p.maxReminderRounds(), p.tokenValidityDays(),
                p.stuckThresholdHours(), p.retryBackoffMinutes(), p.channelOrder(), p.apkUrl(), p.apkIsPlaceholder(), p.engagement(), templates);
        assertThat(admin(put("/api/admin/config").contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsBytes(changed))).status()).isEqualTo(200);
        var r1 = jobs("STU-1001").stream().filter(j -> (int) j.get("round") == 1).findFirst().orElseThrow();
        // anchor 08:00 + 60 min = 09:00 nominal; new window opens 10:00.
        assertThat(inst(r1.get("nominal_due_at"))).isEqualTo(ist("2026-03-11T09:00"));
        assertThat(inst(r1.get("due_at"))).isEqualTo(ist("2026-03-11T10:00"));
        advanceTo("2026-03-11T10:00");
        assertThat(reminderRounds("STU-1001")).isEqualTo(1);
        assertThat(notifications("STU-1001", "FORM_REMINDER")).filteredOn(n -> "PARENT".equals(n.get("recipient_role")))
                .allSatisfy(n -> assertThat((String) n.get("rendered_body")).startsWith("NEW TEMPLATE"));
        assertThat(notifications("STU-1001", "FORM_INVITE").get(0).get("rendered_body")).isEqualTo(inviteBody);

        // Reduce max below rounds already sent (1) -> escalate once.
        Policy lower = new Policy(changed.timezone(), changed.windowStart(), changed.windowEnd(), 60, 0, changed.tokenValidityDays(),
                changed.stuckThresholdHours(), changed.retryBackoffMinutes(), changed.channelOrder(), changed.apkUrl(),
                changed.apkIsPlaceholder(), changed.engagement(), changed.templates());
        admin(put("/api/admin/config").contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsBytes(lower)));
        worker.runDue();
        assertThat(count("select count(*) from attention_item where type = 'ESCALATED'")).isEqualTo(1);
        admin(put("/api/admin/config").contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsBytes(lower)));
        advanceTo("2026-03-12T17:00");
        assertThat(count("select count(*) from attention_item where type = 'ESCALATED'")).isEqualTo(1);
        assertThat(reminderRounds("STU-1001")).isEqualTo(1);

        // Increasing the max does not reopen an escalated stage automatically.
        admin(put("/api/admin/config").contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsBytes(changed)));
        advanceTo("2026-03-13T17:00");
        assertThat(reminderRounds("STU-1001")).isEqualTo(1);
        // ...but an explicit admin reopen does.
        assertThat(adminPost("/api/admin/students/" + studentId("STU-1001") + "/reopen-reminders", Map.of("reason", "try again")).status()).isEqualTo(200);
        advanceTo("2026-03-14T12:00");
        assertThat(reminderRounds("STU-1001")).isGreaterThan(1);

        // Invalid policy is rejected with details and nothing changes.
        Policy invalid = new Policy(p.timezone(), "20:00", "08:00", p.reminderIntervalMinutes(), p.maxReminderRounds(), p.tokenValidityDays(),
                p.stuckThresholdHours(), p.retryBackoffMinutes(), p.channelOrder(), p.apkUrl(), p.apkIsPlaceholder(), p.engagement(), Map.of("FORM_INVITE.PARENT", "{{secret}}"));
        int versionBefore = policy.current().version();
        Resp bad = admin(put("/api/admin/config").contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsBytes(invalid)));
        assertThat(bad.status()).isEqualTo(400);
        assertThat((List<?>) bad.body().get("details")).isNotEmpty();
        assertThat(policy.current().version()).isEqualTo(versionBefore);
    }
}
