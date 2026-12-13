package com.studentonboarding;

import com.studentonboarding.enrollment.EnrollmentService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

class EnrollmentIT extends IntegrationTestBase {
    @Autowired EnrollmentService enrollment;

    @Test
    void A01_successfulPaymentCreatesOneEnrollmentAndParentAndCroIntents() throws Exception {
        setClock(DAY + "T18:00");
        Resp r = pay("STU-1001", "evt-1");
        assertThat(r.status()).isEqualTo(200);
        assertThat(r.body().get("outcome")).isEqualTo("ENROLLED");
        assertThat(stage("STU-1001")).isEqualTo("WAITING_PARENT_FORM");
        assertThat(count("select count(*) from enrollment")).isEqualTo(1);
        var intents = notifications("STU-1001", "FORM_INVITE");
        assertThat(intents).extracting(n -> n.get("recipient_role") + ":" + n.get("channel"))
                .containsExactlyInAnyOrder("PARENT:WHATSAPP", "PARENT:EMAIL", "CRO:EMAIL");
        assertThat(count("select count(*) from stage_history where new_stage = 'WAITING_PARENT_FORM'")).isEqualTo(1);
        worker.runDue();
        assertThat(notifications("STU-1001", "FORM_INVITE")).allSatisfy(n -> assertThat(n.get("status")).isEqualTo("DELIVERED"));
    }

    @Test
    void A02_sameWebhookConcurrentlyAndDistinctEventIdsForSamePayment() throws Exception {
        setClock(DAY + "T18:00");
        ExecutorService pool = Executors.newFixedThreadPool(8);
        List<Callable<String>> calls = new ArrayList<>();
        for (int i = 0; i < 8; i++) calls.add(() -> enrollment.enrollFromPayment("evt-same", "pay-1", "STU-1001", "STANDARD", "hash-1").outcome());
        List<String> outcomes = new ArrayList<>();
        for (Future<String> f : pool.invokeAll(calls)) outcomes.add(f.get());
        pool.shutdown();
        assertThat(outcomes).containsOnlyOnce("ENROLLED");
        assertThat(outcomes.stream().filter("DUPLICATE_IGNORED"::equals)).hasSize(7);
        // Gateway re-sends the same payment under new event ids.
        assertThat(pay("STU-1001", "evt-other-1").body().get("outcome")).isEqualTo("ALREADY_ENROLLED");
        assertThat(pay("STU-1001", "evt-other-2").body().get("outcome")).isEqualTo("ALREADY_ENROLLED");
        assertThat(count("select count(*) from enrollment")).isEqualTo(1);
        assertThat(notifications("STU-1001", "FORM_INVITE")).hasSize(3);
        assertThat(count("select count(*) from stage_history")).isEqualTo(1);
        // Same event id with a different payload is a conflict, not a silent replay.
        assertThat(callWebhookRaw("{\"eventId\":\"evt-other-1\",\"type\":\"payment.succeeded\",\"paymentId\":\"pay-X\",\"status\":\"SUCCEEDED\",\"enrollmentCode\":\"STU-1001\"}").status()).isEqualTo(409);
    }

    @Test
    void A03_trialTwiceThenPaymentKeepsOnePipeline() throws Exception {
        String id = studentId("STU-1002").toString();
        Resp t1 = admin(post("/api/admin/students/" + id + "/trial").header("Idempotency-Key", "trial-key-0001"));
        Resp t2 = admin(post("/api/admin/students/" + id + "/trial").header("Idempotency-Key", "trial-key-0001"));
        Resp t3 = admin(post("/api/admin/students/" + id + "/trial").header("Idempotency-Key", "trial-key-0002"));
        assertThat(t1.body().get("outcome")).isEqualTo("ENROLLED");
        assertThat(t2.body().get("outcome")).isEqualTo("DUPLICATE_IGNORED");
        assertThat(t3.body().get("outcome")).isEqualTo("ALREADY_ENROLLED");
        assertThat(t1.body().get("enrollmentId")).isEqualTo(t2.body().get("enrollmentId")).isEqualTo(t3.body().get("enrollmentId"));
        Resp paid = pay("STU-1002", "evt-after-trial");
        assertThat(paid.body().get("outcome")).isEqualTo("ALREADY_ENROLLED_PAYMENT_RECORDED");
        assertThat(paid.body().get("enrollmentId")).isEqualTo(t1.body().get("enrollmentId"));
        assertThat(count("select count(*) from enrollment where student_id = :s", "s", studentId("STU-1002"))).isEqualTo(1);
        assertThat(count("select count(*) from enrollment where paid_at is not null")).isEqualTo(1);
        assertThat(notifications("STU-1002", "FORM_INVITE")).hasSize(3);
        // Reusing an idempotency key for another student is rejected.
        String other = studentId("STU-1003").toString();
        assertThat(admin(post("/api/admin/students/" + other + "/trial").header("Idempotency-Key", "trial-key-0001")).status()).isEqualTo(409);
        assertThat(count("select count(*) from audit_log where action = 'GRANT_TRIAL'")).isEqualTo(2);
    }

    @Test
    void A04_failedOrInvalidPaymentCreatesNothing() throws Exception {
        assertThat(callWebhookRaw("{\"eventId\":\"e1\",\"type\":\"payment.failed\",\"paymentId\":\"p1\",\"status\":\"FAILED\",\"enrollmentCode\":\"STU-1001\"}").status()).isEqualTo(422);
        assertThat(callWebhookRaw("{\"eventId\":\"e2\",\"type\":\"payment.succeeded\",\"paymentId\":\"p1\",\"status\":\"SUCCEEDED\",\"enrollmentCode\":\"STU-9999\"}").status()).isEqualTo(404);
        assertThat(callWebhookRaw("{\"eventId\":\"e3\",\"type\":\"payment.succeeded\"}").status()).isEqualTo(400);
        assertThat(callWebhookRaw("not json").status()).isEqualTo(400);
        byte[] body = "{\"eventId\":\"e4\",\"type\":\"payment.succeeded\",\"paymentId\":\"p\",\"status\":\"SUCCEEDED\",\"enrollmentCode\":\"STU-1001\"}".getBytes();
        Resp unsigned = call(post("/api/webhooks/payment").contentType(MediaType.APPLICATION_JSON).content(body).header("X-Signature", "sha256=deadbeef"));
        assertThat(unsigned.status()).isEqualTo(401);
        assertThat(count("select count(*) from enrollment")).isZero();
        assertThat(count("select count(*) from inbound_event")).isZero();
        assertThat(count("select count(*) from notification")).isZero();
        assertThat(stage("STU-1001")).isEqualTo("PROSPECT");
    }

    @Test
    void siblingsSharingAParentPhoneAreEnrolledIndependently() throws Exception {
        assertThat(pay("STU-1003", "evt-ishaan").body().get("outcome")).isEqualTo("ENROLLED");
        assertThat(stage("STU-1004")).isEqualTo("PROSPECT");
        assertThat(pay("STU-1004", "evt-anya").body().get("outcome")).isEqualTo("ENROLLED");
        assertThat(count("select count(*) from enrollment")).isEqualTo(2);
        assertThat(parentToken("STU-1003")).isNotEqualTo(parentToken("STU-1004"));
    }

    private Resp callWebhookRaw(String raw) throws Exception {
        byte[] b = raw.getBytes();
        return call(post("/api/webhooks/payment").contentType(MediaType.APPLICATION_JSON).content(b).header("X-Signature", signer.sign(b)));
    }

    @SuppressWarnings("unused")
    private static Map<String, Object> m(Object... kv) { return Map.of(); }
}
