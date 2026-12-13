package com.studentonboarding;

import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

class SecurityIT extends IntegrationTestBase {

    @Test
    void A27_unauthorizedAdminAndStudentAccessIsRejected() throws Exception {
        String id = studentId("STU-1001").toString();
        assertThat(call(get("/api/admin/students")).status()).isEqualTo(401);
        assertThat(call(get("/api/admin/students/" + id)).status()).isEqualTo(401);
        assertThat(call(post("/api/admin/students/" + id + "/pause").contentType(MediaType.APPLICATION_JSON).content("{\"reason\":\"x\"}")).status()).isIn(401, 403);
        // Admin session without CSRF token cannot mutate.
        assertThat(call(post("/api/admin/students/" + id + "/pause").with(user("admin").roles("ADMIN"))
                .contentType(MediaType.APPLICATION_JSON).content("{\"reason\":\"x\"}")).status()).isEqualTo(403);
        // Wrong admin password.
        assertThat(call(post("/api/auth/login").with(org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf())
                .contentType(MediaType.APPLICATION_JSON).content("{\"username\":\"admin\",\"password\":\"nope\"}")).status()).isEqualTo(401);

        setClock(DAY + "T18:00");
        enrollAndSubmitForm("STU-1001", null);
        enrollAndSubmitForm("STU-1002", null);
        String aarav = loginToken("aarav");
        String diya = loginToken("diya");
        // Student token is useless on admin routes; admin session is useless on student routes.
        assertThat(call(get("/api/admin/students").header("Authorization", "Bearer " + aarav)).status()).isEqualTo(401);
        assertThat(call(get("/api/student/questionnaire").with(user("admin").roles("ADMIN"))).status()).isEqualTo(401);
        assertThat(call(get("/api/student/questionnaire").header("Authorization", "Bearer forged-token")).status()).isEqualTo(401);
        // Each student only sees and changes their own session; there is no student id parameter to tamper with.
        answer(aarav, "Q1", "YES");
        assertThat(questionnaire(diya).body().get("answered").toString()).doesNotContain("Q1");
        assertThat(call(get("/api/student/questionnaire?studentId=" + studentId("STU-1001")).header("Authorization", "Bearer " + diya))
                .body().get("answered").toString()).doesNotContain("Q1");
        // Errors never leak stack traces or tokens.
        Resp r = call(get("/api/parent/onboarding/" + "x".repeat(30)));
        assertThat(r.status()).isEqualTo(404);
        assertThat(r.body().keySet()).containsExactlyInAnyOrder("error", "message");
        // Demo/internal routes require admin.
        assertThat(call(post("/api/admin/demo/reset").contentType(MediaType.APPLICATION_JSON).content("{\"confirm\":\"RESET\"}")).status()).isIn(401, 403);
        assertThat(call(get("/api/admin/notifications")).status()).isEqualTo(401);
        assertThat(call(get("/api/admin/demo/outbox").with(user("admin").roles("ADMIN"))).body()).isEqualTo(Map.of());
    }

    @Test
    void adminDetailAndNotificationsNeverExposeLinks() throws Exception {
        setClock(DAY + "T18:00");
        pay("STU-1001", "evt-1");
        worker.runDue();
        String token = parentToken("STU-1001");
        String detail = mvc.perform(get("/api/admin/students/" + studentId("STU-1001")).with(user("admin").roles("ADMIN"))).andReturn().getResponse().getContentAsString();
        String notifs = mvc.perform(get("/api/admin/notifications").with(user("admin").roles("ADMIN"))).andReturn().getResponse().getContentAsString();
        String outbox = mvc.perform(get("/api/admin/demo/outbox").with(user("admin").roles("ADMIN"))).andReturn().getResponse().getContentAsString();
        assertThat(detail).doesNotContain(token);
        assertThat(notifs).doesNotContain(token).contains("<onboarding-link>");
        assertThat(outbox).doesNotContain(token).contains("/onboard/[redacted]");
    }
}
