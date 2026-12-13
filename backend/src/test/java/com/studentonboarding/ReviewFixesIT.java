package com.studentonboarding;

import com.studentonboarding.policy.Policy;
import com.studentonboarding.policy.PolicyService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

/** Regression tests for issues found in code review. */
class ReviewFixesIT extends IntegrationTestBase {
    @Autowired PolicyService policy;

    private void savePolicy(Policy p) throws Exception {
        assertThat(admin(put("/api/admin/config").contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsBytes(p))).status()).isEqualTo(200);
    }

    private Policy withMax(Policy p, int max) {
        return new Policy(p.timezone(), p.windowStart(), p.windowEnd(), p.reminderIntervalMinutes(), max, p.tokenValidityDays(),
                p.stuckThresholdHours(), p.retryBackoffMinutes(), p.channelOrder(), p.apkUrl(), p.apkIsPlaceholder(), p.engagement(), p.templates());
    }

    private long reminderRounds(String code) {
        return notifications(code, "FORM_REMINDER").stream().map(n -> n.get("job_id")).distinct().count();
    }

    private String jobStatus(String code, String kind, int round) {
        return jobs(code).stream().filter(j -> kind.equals(j.get("kind")) && (int) j.get("round") == round)
                .map(j -> (String) j.get("status")).findFirst().orElse("NONE");
    }

    @Test
    void raisingMaxWhileEscalationIsPendingSendsTheExtraRoundsFirst() throws Exception {
        setClock(DAY + "T18:00");
        advanceTo("2026-03-11T08:00");
        pay("STU-1001", "evt-1");
        advanceTo("2026-03-12T09:00");   // rounds 1-3 sent; escalation "after-3" pending for 12:00
        assertThat(reminderRounds("STU-1001")).isEqualTo(3);
        assertThat(jobStatus("STU-1001", "ESCALATION", 3)).isEqualTo("PENDING");

        savePolicy(withMax(policy.current().policy(), 5));
        assertThat(jobStatus("STU-1001", "ESCALATION", 3)).isEqualTo("CANCELLED");
        assertThat(jobStatus("STU-1001", "ROUND", 4)).isEqualTo("PENDING");

        advanceTo("2026-03-14T12:00");
        assertThat(reminderRounds("STU-1001")).isEqualTo(5);
        assertThat(notifications("STU-1001", "ESCALATION")).hasSize(1);
        assertThat(count("select count(*) from attention_item where type = 'ESCALATED'")).isEqualTo(1);
    }

    @Test
    void reopenRevivesAFailedRoundInsteadOfReportingFalseSuccess() throws Exception {
        setClock(DAY + "T18:00");
        advanceTo("2026-03-11T08:00");
        pay("STU-1001", "evt-1");
        advanceTo("2026-03-11T12:00");   // round 1 sent, round 2 pending
        jdbc.sql("update scheduled_job set status = 'FAILED', attempts = 5, last_error = 'boom' where student_id = :s and kind = 'ROUND' and round = 2")
                .param("s", studentId("STU-1001")).update();

        assertThat(adminPost("/api/admin/students/" + studentId("STU-1001") + "/reopen-reminders", Map.of("reason", "retry")).status()).isEqualTo(200);
        assertThat(jobStatus("STU-1001", "ROUND", 2)).isEqualTo("PENDING");
        advanceTo("2026-03-11T19:00");
        assertThat(reminderRounds("STU-1001")).isEqualTo(2);
    }

    @Test
    void disablingNudgesStopsChecksThatWereAlreadyPlanned() throws Exception {
        setClock(DAY + "T18:00");
        enrollAndSubmitForm("STU-1001", "+919900000201");
        setClock("2026-03-11T09:00");
        String t = loginToken("aarav");
        answer(t, "Q1", "NO");
        answer(t, "Q4", "HEALTH");
        worker.runDue();   // planner creates the 18:00 check
        assertThat(count("select count(*) from scheduled_job where kind = 'LOG_CHECK' and status = 'PENDING'")).isPositive();

        Policy p = policy.current().policy();
        savePolicy(new Policy(p.timezone(), p.windowStart(), p.windowEnd(), p.reminderIntervalMinutes(), p.maxReminderRounds(),
                p.tokenValidityDays(), p.stuckThresholdHours(), p.retryBackoffMinutes(), p.channelOrder(), p.apkUrl(), p.apkIsPlaceholder(),
                new Policy.Engagement(false, p.engagement().dailyLogCheckTime(), p.engagement().parentDelayMinutes()), p.templates()));
        advanceTo("2026-03-13T09:00");
        assertThat(notifications("STU-1001", "LOG_NUDGE_STUDENT")).isEmpty();
        assertThat(notifications("STU-1001", "LOG_NUDGE_PARENT")).isEmpty();
    }

    @Test
    void deliveryErrorsBackOffAndAreGivenUpWithAnAttentionItem() throws Exception {
        setClock("2026-03-11T09:00");
        pay("STU-1001", "evt-1");
        // Simulate a rotated token key: the parent link can no longer be decrypted at send time.
        jdbc.sql("update onboarding_token set token_ciphertext = 'not-a-ciphertext' where student_id = :s").param("s", studentId("STU-1001")).update();

        worker.runDue();
        var parentLinks = notifications("STU-1001", "FORM_INVITE").stream().filter(n -> "PARENT".equals(n.get("recipient_role"))).toList();
        assertThat(parentLinks).isNotEmpty().allSatisfy(n -> {
            assertThat(n.get("worker_errors")).isEqualTo(1);          // tried once, not 50 times in a tight loop
            assertThat(n.get("lease_owner")).isNull();
            assertThat(inst(n.get("due_at"))).isEqualTo(ist("2026-03-11T09:01"));
        });

        // Backoff 1, 2, 4 ... capped at 60 min: errors 2-9 keep retrying, the 10th gives up (about 4 hours in).
        java.time.Instant t = ist("2026-03-11T09:00");
        int[] waits = {1, 2, 4, 8, 16, 32, 60, 60, 60};
        for (int i = 0; i < waits.length; i++) {
            t = t.plusSeconds(waits[i] * 60L);
            clock.advanceTo(t);
            worker.runDue();
            if (i == waits.length - 2) {
                assertThat(notifications("STU-1001", "FORM_INVITE")).filteredOn(n -> "PARENT".equals(n.get("recipient_role")))
                        .allSatisfy(n -> assertThat(n.get("status")).isEqualTo("QUEUED"));
            }
        }
        assertThat(t).isEqualTo(ist("2026-03-11T13:03"));
        assertThat(notifications("STU-1001", "FORM_INVITE")).filteredOn(n -> "PARENT".equals(n.get("recipient_role")))
                .allSatisfy(n -> {
                    assertThat(n.get("status")).isEqualTo("PERMANENT_FAILURE");
                    assertThat(n.get("worker_errors")).isEqualTo(10);
                    assertThat((String) n.get("last_error")).startsWith("WORKER_GAVE_UP");
                });
        assertThat(count("select count(*) from attention_item where type = 'SEND_FAILED' and resolved_at is null")).isEqualTo(parentLinks.size());
    }
}
