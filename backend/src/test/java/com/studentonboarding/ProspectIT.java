package com.studentonboarding;

import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;

import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/** Admin-created CROs and prospects (the non-demo entry point), through to enrollment and first login. */
class ProspectIT extends IntegrationTestBase {

    @Test
    void adminCreatesCroAndProspectThenPaymentAndLoginWork() throws Exception {
        Resp cro = adminPost("/api/admin/cros", Map.of("name", "Nisha Kapoor", "email", "Nisha.K@Example.test"));
        assertThat(cro.status()).isEqualTo(200);
        String croId = cro.body().get("id").toString();

        Map<String, Object> req = new HashMap<>(Map.of("name", "Tara Kapoor", "loginId", "tara", "croId", croId,
                "parent", Map.of("name", "Sunil Kapoor", "phone", "+91 99000 00777", "email", "sunil.k@example.test")));
        Resp created = adminPost("/api/admin/students", req);
        assertThat(created.status()).isEqualTo(200);
        String code = created.body().get("enrollmentCode").toString();
        String password = created.body().get("initialPassword").toString();
        assertThat(code).isEqualTo("STU-1007");                       // sequence continues after the seeded codes
        assertThat(password).hasSize(12).isNotEqualTo("student123");
        assertThat(stage(code)).isEqualTo("PROSPECT");
        assertThat(jdbc.sql("select phone from parent p join student s on s.parent_id = p.id where s.enrollment_code = :c")
                .param("c", code).query(String.class).single()).isEqualTo("+919900000777");   // normalised
        assertThat(jdbc.sql("select password_hash from student where enrollment_code = :c").param("c", code)
                .query(String.class).single()).doesNotContain(password);                         // only a hash is stored
        assertThat(count("select count(*) from audit_log where action = 'CREATE_PROSPECT'")).isEqualTo(1);

        // Same login id again -> field error, nothing created.
        Resp dup = adminPost("/api/admin/students", req);
        assertThat(dup.status()).isEqualTo(400);
        assertThat(dup.body().get("details").toString()).contains("loginId");

        // Sibling under the existing parent.
        String parentId = jdbc.sql("select parent_id::text from student where enrollment_code = :c").param("c", code).query(String.class).single();
        Resp sibling = adminPost("/api/admin/students", Map.of("name", "Veer Kapoor", "loginId", "veer", "croId", croId, "existingParentId", parentId));
        assertThat(sibling.status()).isEqualTo(200);
        assertThat(sibling.body().get("enrollmentCode")).isEqualTo("STU-1008");

        // The created prospect enrolls via the normal payment path and can log in with the one-time password.
        setClock(DAY + "T18:00");
        assertThat(pay(code, "evt-tara").body().get("outcome")).isEqualTo("ENROLLED");
        assertThat(stage(code)).isEqualTo("WAITING_PARENT_FORM");
        Resp early = call(post("/api/student/login").contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsBytes(Map.of("loginId", "tara", "password", password))));
        assertThat(early.status()).isEqualTo(409);                    // right password, but parent form not done yet
        assertThat(submitForm(parentToken(code), null).status()).isEqualTo(200);
        Resp login = call(post("/api/student/login").contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsBytes(Map.of("loginId", "tara", "password", password))));
        assertThat(login.status()).isEqualTo(200);
        assertThat(stage(code)).isEqualTo("QUESTIONNAIRE");
    }

    @Test
    void invalidInputIsRejectedWithFieldErrors() throws Exception {
        Resp badCro = adminPost("/api/admin/cros", Map.of("name", "X", "email", "not-an-email", "phone", "12345"));
        assertThat(badCro.status()).isEqualTo(400);
        assertThat(badCro.body().get("details").toString()).contains("name", "email", "phone");

        Resp bad = adminPost("/api/admin/students", Map.of("name", "Tara", "loginId", "Bad Login!", "croId", "00000000-0000-0000-0000-000000000000",
                "parent", Map.of("name", "Sunil", "phone", "99000")));
        assertThat(bad.status()).isEqualTo(400);
        assertThat(bad.body().get("details").toString()).contains("loginId", "croId", "parent.phone");
        assertThat(count("select count(*) from student")).isEqualTo(6);
        assertThat(count("select count(*) from parent where name = 'Sunil'")).isZero();
    }
}
