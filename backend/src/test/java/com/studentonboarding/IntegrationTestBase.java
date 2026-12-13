package com.studentonboarding;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.studentonboarding.common.AppClock;
import com.studentonboarding.demo.DemoService;
import com.studentonboarding.enrollment.WebhookSigner;
import com.studentonboarding.parent.TokenService;
import com.studentonboarding.scheduler.Worker;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/**
 * Integration tests run against a real PostgreSQL (embedded binaries) with real constraints and
 * transactions. The JVM timezone is America/New_York (see pom) to prove IST is used, not server time.
 * Each test starts from the seeded synthetic scenario with the clock at 2026-03-10 17:55 IST.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
public abstract class IntegrationTestBase {
    protected static final ZoneId IST = ZoneId.of("Asia/Kolkata");
    protected static final String DAY = "2026-03-10";

    @Autowired protected MockMvc mvc;
    @Autowired protected JdbcClient jdbc;
    @Autowired protected AppClock clock;
    @Autowired protected Worker worker;
    @Autowired protected DemoService demo;
    @Autowired protected WebhookSigner signer;
    @Autowired protected TokenService tokens;
    @Autowired protected ObjectMapper json;

    @BeforeEach
    void resetScenario() {
        demo.reset("test");
        clock.resetTo(ist(DAY + "T17:55"));
    }

    protected static Instant ist(String localDateTime) {
        return LocalDateTime.parse(localDateTime).atZone(IST).toInstant();
    }

    protected void setClock(String istLocal) {
        clock.advanceTo(ist(istLocal));
    }

    /** Advance the demo clock stepping through every due instant, running the worker at each. */
    protected void advanceTo(String istLocal) {
        demo.advance(null, istLocal, true, "test");
    }

    protected UUID studentId(String code) {
        return jdbc.sql("select id from student where enrollment_code = :c").param("c", code).query(UUID.class).single();
    }

    protected String stage(String code) {
        return jdbc.sql("select stage from student where enrollment_code = :c").param("c", code).query(String.class).single();
    }

    // ---------- HTTP helpers ----------
    protected record Resp(int status, Map<String, Object> body) {}

    protected Resp call(MockHttpServletRequestBuilder req) throws Exception {
        MockHttpServletResponse r = mvc.perform(req).andReturn().getResponse();
        String s = r.getContentAsString();
        Map<String, Object> body = s.isBlank() || !s.trim().startsWith("{") ? Map.of() : json.readValue(s, new TypeReference<>() {});
        return new Resp(r.getStatus(), body);
    }

    protected Resp admin(MockHttpServletRequestBuilder req) throws Exception {
        return call(req.with(user("admin").roles("ADMIN")).with(csrf()));
    }

    protected Resp adminPost(String url, Object body) throws Exception {
        return admin(post(url).contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsBytes(body)));
    }

    protected Resp pay(String code, String eventId) throws Exception {
        byte[] body = json.writeValueAsBytes(Map.of("eventId", eventId, "type", "payment.succeeded", "paymentId", "pay_" + code,
                "status", "SUCCEEDED", "enrollmentCode", code));
        return call(post("/api/webhooks/payment").contentType(MediaType.APPLICATION_JSON).content(body).header("X-Signature", signer.sign(body)));
    }

    protected String parentToken(String code) {
        String link = tokens.currentLink(studentId(code)).orElseThrow();
        return link.substring(link.lastIndexOf('/') + 1);
    }

    protected Resp submitForm(String token, String studentPhone) throws Exception {
        Map<String, Object> f = Map.of("studentName", "Aarav Sharma", "studentPhone", studentPhone == null ? "" : studentPhone,
                "parentName", "Neha Sharma", "parentPhone", "+919900000101", "parentEmail", "neha.sharma@example.test", "consent", true);
        return call(post("/api/parent/onboarding/" + token).contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsBytes(f)));
    }

    protected Resp studentLogin(String loginId) throws Exception {
        return call(post("/api/student/login").contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsBytes(Map.of("loginId", loginId, "password", "student123"))));
    }

    protected String loginToken(String loginId) throws Exception {
        Resp r = studentLogin(loginId);
        assertThat(r.status()).isEqualTo(200);
        return (String) r.body().get("token");
    }

    protected Resp answer(String token, String q, String v) throws Exception {
        return call(post("/api/student/questionnaire/answers").header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsBytes(Map.of("questionId", q, "value", v))));
    }

    protected Resp questionnaire(String token) throws Exception {
        return call(get("/api/student/questionnaire").header("Authorization", "Bearer " + token));
    }

    /** Drive a seeded student (Aarav by default data) to WAITING_FIRST_LOGIN. */
    protected void enrollAndSubmitForm(String code, String studentPhone) throws Exception {
        assertThat(pay(code, "evt-" + code).status()).isEqualTo(200);
        worker.runDue();
        assertThat(submitForm(parentToken(code), studentPhone).body().get("status")).isEqualTo("SUBMITTED");
        worker.runDue();
    }

    // ---------- DB helpers ----------
    protected List<Map<String, Object>> notifications(String code) {
        return jdbc.sql("select * from notification where student_id = :s order by created_at, logical_key")
                .param("s", studentId(code)).query().listOfRows();
    }

    protected List<Map<String, Object>> notifications(String code, String purpose) {
        return notifications(code).stream().filter(n -> purpose.equals(n.get("purpose"))).toList();
    }

    protected long count(String sql, Object... kv) {
        var spec = jdbc.sql(sql);
        for (int i = 0; i < kv.length; i += 2) spec = spec.param((String) kv[i], kv[i + 1]);
        return spec.query(Long.class).single();
    }

    protected List<Map<String, Object>> jobs(String code) {
        return jdbc.sql("select * from scheduled_job where student_id = :s order by created_at").param("s", studentId(code)).query().listOfRows();
    }

    /** listOfRows() returns java.sql.Timestamp for timestamptz; normalise to Instant. */
    protected static Instant inst(Object o) {
        if (o instanceof java.sql.Timestamp t) return t.toInstant();
        if (o instanceof java.time.OffsetDateTime t) return t.toInstant();
        return (Instant) o;
    }

    protected long providerMessages() {
        return count("select count(*) from mock_provider_message");
    }
}
