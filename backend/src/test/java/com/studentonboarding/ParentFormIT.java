package com.studentonboarding;

import com.studentonboarding.parent.ParentFormRequest;
import com.studentonboarding.parent.ParentFormService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

class ParentFormIT extends IntegrationTestBase {
    @Autowired ParentFormService forms;

    @Test
    void A08_validFormWithStudentMobile() throws Exception {
        setClock(DAY + "T18:00");
        pay("STU-1001", "evt-1");
        worker.runDue();
        String token = parentToken("STU-1001");
        Resp ctx = call(get("/api/parent/onboarding/" + token));
        assertThat(ctx.body()).containsEntry("status", "OPEN").containsEntry("studentFirstName", "Aarav");
        assertThat(ctx.body()).doesNotContainKeys("studentId", "id", "parentPhone");
        assertThat(submitForm(token, "+91 99000-00201").body().get("status")).isEqualTo("SUBMITTED");
        assertThat(stage("STU-1001")).isEqualTo("WAITING_FIRST_LOGIN");
        assertThat(count("select count(*) from parent_submission")).isEqualTo(1);
        assertThat(count("select count(*) from onboarding_token where consumed_at is not null")).isEqualTo(1);
        assertThat(jdbc.sql("select student_phone from student where enrollment_code = 'STU-1001'").query(String.class).single()).isEqualTo("+919900000201");
        assertThat(notifications("STU-1001", "APK_INVITE")).extracting(n -> n.get("recipient_role") + ":" + n.get("channel") + ":" + n.get("status"))
                .containsExactlyInAnyOrder("PARENT:WHATSAPP:QUEUED", "STUDENT:SMS:QUEUED");
        worker.runDue();
        assertThat(notifications("STU-1001", "APK_INVITE")).allSatisfy(n -> assertThat(n.get("status")).isEqualTo("DELIVERED"));
        // The real APK link is only substituted at send time.
        String body = jdbc.sql("select body from mock_provider_message where idempotency_key like '%WAITING_FIRST_LOGIN:ROUND:0:STUDENT:SMS'").query(String.class).single();
        assertThat(body).contains("http://test.local/apk/");
    }

    @Test
    void A09_noStudentMobileSkipsThatRecipientVisibly() throws Exception {
        setClock(DAY + "T18:00");
        enrollAndSubmitForm("STU-1001", null);
        var apk = notifications("STU-1001", "APK_INVITE");
        assertThat(apk).extracting(n -> n.get("recipient_role") + ":" + n.get("status"))
                .containsExactlyInAnyOrder("PARENT:DELIVERED", "STUDENT:SKIPPED");
        assertThat(apk).filteredOn(n -> "STUDENT".equals(n.get("recipient_role")))
                .allSatisfy(n -> assertThat((String) n.get("status_note")).contains("student mobile not provided"));
        assertThat(count("select count(*) from attention_item")).isZero();
    }

    @Test
    void A10_expiredRevokedTamperedAndCrossStudentTokensAreRejected() throws Exception {
        setClock(DAY + "T18:00");
        pay("STU-1001", "evt-1");
        pay("STU-1002", "evt-2");
        worker.runDue();
        String aarav = parentToken("STU-1001");
        String diya = parentToken("STU-1002");

        assertThat(call(get("/api/parent/onboarding/AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA")).status()).isEqualTo(404);
        assertThat(call(get("/api/parent/onboarding/" + aarav.substring(0, aarav.length() - 2) + "xx")).status()).isEqualTo(404);
        assertThat(call(get("/api/parent/onboarding/%27%20or%201=1")).status()).isIn(400, 404);
        assertThat(submitForm("tampered-token-value-123456", null).status()).isEqualTo(404);

        // Aarav's token only ever touches Aarav.
        submitForm(aarav, null);
        assertThat(stage("STU-1001")).isEqualTo("WAITING_FIRST_LOGIN");
        assertThat(stage("STU-1002")).isEqualTo("WAITING_PARENT_FORM");
        assertThat(count("select count(*) from parent_submission where student_id = :s", "s", studentId("STU-1002"))).isZero();

        // Expiry (7 days) -> 410; an admin resend rotates the link and revokes the old one -> 410.
        advanceTo("2026-03-18T09:00");
        Resp expired = call(get("/api/parent/onboarding/" + diya));
        assertThat(expired.status()).isEqualTo(410);
        assertThat(expired.body().get("error")).isEqualTo("LINK_EXPIRED");
        assertThat(expired.body().toString()).doesNotContain(diya);
        assertThat(adminPost("/api/admin/students/" + studentId("STU-1002") + "/resend",
                Map.of("reason", "link expired", "requestId", UUID.randomUUID().toString())).status()).isEqualTo(200);
        Resp revoked = call(get("/api/parent/onboarding/" + diya));
        assertThat(revoked.status()).isEqualTo(410);
        assertThat(revoked.body().get("error")).isEqualTo("LINK_REVOKED");
        String fresh = parentToken("STU-1002");
        assertThat(fresh).isNotEqualTo(diya);
        worker.runDue();
        String sent = jdbc.sql("select body from mock_provider_message where idempotency_key like '%MANUAL%PARENT:WHATSAPP'").query(String.class).single();
        assertThat(sent).contains(fresh).doesNotContain(diya);
        assertThat(submitForm(fresh, null).body().get("status")).isEqualTo("SUBMITTED");
    }

    @Test
    void A11_repeatedAndConcurrentSubmissionsProduceOneTransition() throws Exception {
        setClock(DAY + "T18:00");
        pay("STU-1001", "evt-1");
        worker.runDue();
        String token = parentToken("STU-1001");
        ParentFormRequest req = new ParentFormRequest("Aarav Sharma", "+919900000201", "Neha Sharma", "+919900000101", "neha.sharma@example.test", true);
        ExecutorService pool = Executors.newFixedThreadPool(6);
        List<Callable<Object>> calls = new ArrayList<>();
        for (int i = 0; i < 6; i++) calls.add(() -> forms.submit(token, req).get("status"));
        List<Object> results = new ArrayList<>();
        for (Future<Object> f : pool.invokeAll(calls)) results.add(f.get());
        pool.shutdown();
        assertThat(results).containsOnlyOnce("SUBMITTED");
        assertThat(results.stream().filter("ALREADY_COMPLETED"::equals)).hasSize(5);
        assertThat(submitForm(token, null).body().get("status")).isEqualTo("ALREADY_COMPLETED");
        assertThat(count("select count(*) from parent_submission")).isEqualTo(1);
        assertThat(count("select count(*) from stage_history where new_stage = 'WAITING_FIRST_LOGIN'")).isEqualTo(1);
        assertThat(notifications("STU-1001", "APK_INVITE")).hasSize(2);
        assertThat(call(get("/api/parent/onboarding/" + token)).body()).containsEntry("status", "COMPLETED");
    }
}
