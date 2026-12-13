package com.studentonboarding;

import com.studentonboarding.questionnaire.Definition;
import com.studentonboarding.questionnaire.Definition.QuestionDef;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

class LoginQuestionnaireIT extends IntegrationTestBase {

    @SuppressWarnings("unchecked")
    private List<String> contentIds(Resp r) {
        return ((List<Map<String, Object>>) r.body().get("content")).stream().map(c -> (String) c.get("id")).toList();
    }

    @SuppressWarnings("unchecked")
    private String next(Resp r) {
        Map<String, Object> q = (Map<String, Object>) r.body().get("nextQuestion");
        return q == null ? null : (String) q.get("id");
    }

    @Test
    void A13_downloadClickDoesNotAdvanceButFirstLoginDoesOnce() throws Exception {
        setClock(DAY + "T18:00");
        enrollAndSubmitForm("STU-1001", "+919900000201");
        String apk = jdbc.sql("select apk_code from student where enrollment_code = 'STU-1001'").query(String.class).single();
        var click = mvc.perform(get("/apk/" + apk)).andReturn().getResponse();
        assertThat(click.getStatus()).isEqualTo(200);
        assertThat(click.getContentAsString()).contains("not proof of installation");
        assertThat(stage("STU-1001")).isEqualTo("WAITING_FIRST_LOGIN");
        assertThat(count("select count(*) from activity_event where type = 'APK_DOWNLOAD_CLICK'")).isEqualTo(1);

        setClock(DAY + "T19:00");
        Resp first = studentLogin("aarav");
        assertThat(first.body()).containsEntry("firstLogin", true).containsEntry("stage", "QUESTIONNAIRE");
        var firstLoginAt = jdbc.sql("select first_login_at from student where enrollment_code = 'STU-1001'").query((rs, n) -> rs.getObject(1, java.time.OffsetDateTime.class)).single();
        setClock(DAY + "T19:30");
        Resp again = studentLogin("aarav");
        assertThat(again.body()).containsEntry("firstLogin", false);
        assertThat(jdbc.sql("select first_login_at from student where enrollment_code = 'STU-1001'").query((rs, n) -> rs.getObject(1, java.time.OffsetDateTime.class)).single()).isEqualTo(firstLoginAt);
        assertThat(count("select count(*) from stage_history where new_stage = 'QUESTIONNAIRE'")).isEqualTo(1);
        assertThat(count("select count(*) from questionnaire_session")).isEqualTo(1);
        advanceTo("2026-03-12T18:00");
        assertThat(notifications("STU-1001", "APK_REMINDER")).isEmpty();
        assertThat(jobs("STU-1001")).filteredOn(j -> "WAITING_FIRST_LOGIN".equals(j.get("stage")) && "PENDING".equals(j.get("status"))).isEmpty();
    }

    @Test
    void loginBeforeParentFormIsRejected() throws Exception {
        pay("STU-1001", "evt-1");
        Resp r = studentLogin("aarav");
        assertThat(r.status()).isEqualTo(409);
        assertThat(stage("STU-1001")).isEqualTo("WAITING_PARENT_FORM");
    }

    @Test
    void A14_noPathSkipsExamQuestionsAndContent() throws Exception {
        setClock(DAY + "T18:00");
        enrollAndSubmitForm("STU-1001", null);
        String t = loginToken("aarav");
        assertThat(next(questionnaire(t))).isEqualTo("Q1");
        Resp r = answer(t, "Q1", "NO");
        assertThat(next(r)).isEqualTo("Q4");
        assertThat(contentIds(r)).doesNotContain("C_EXAM_PLAN", "C_JEE", "C_NEET");
        assertThat(answer(t, "Q2", "JEE").status()).isEqualTo(409);
        assertThat(answer(t, "Q3", "4").status()).isEqualTo(409);
        r = answer(t, "Q4", "HEALTH");
        assertThat(r.body().get("status")).isEqualTo("COMPLETED");
        assertThat(contentIds(r)).containsExactlyInAnyOrder("C_WELCOME", "C_HEALTH");
        assertThat(stage("STU-1001")).isEqualTo("ACTIVE");
        assertThat(count("select count(*) from questionnaire_answer")).isEqualTo(2);
        assertThat(jdbc.sql("select onboarded_at is not null from student where enrollment_code = 'STU-1001'").query(Boolean.class).single()).isTrue();
    }

    @Test
    void A15_yesPathBusinessGoalAndInvalidAnswers() throws Exception {
        setClock(DAY + "T18:00");
        enrollAndSubmitForm("STU-1001", null);
        String t = loginToken("aarav");
        assertThat(answer(t, "Q4", "BUSINESS").body().get("error")).isEqualTo("OUT_OF_ORDER");
        assertThat(answer(t, "Q1", "MAYBE").status()).isEqualTo(400);
        assertThat(answer(t, "Q99", "YES").status()).isEqualTo(400);
        assertThat(next(answer(t, "Q1", "YES"))).isEqualTo("Q2");
        assertThat(answer(t, "Q1", "NO").body().get("error")).isEqualTo("ANSWER_IMMUTABLE");
        assertThat(answer(t, "Q1", "YES").status()).isEqualTo(200);    // identical repeat is idempotent
        assertThat(answer(t, "Q2", "XYZ").status()).isEqualTo(400);
        assertThat(next(answer(t, "Q2", "JEE"))).isEqualTo("Q3");
        assertThat(answer(t, "Q3", "30").status()).isEqualTo(400);
        assertThat(answer(t, "Q3", "abc").status()).isEqualTo(400);
        assertThat(next(answer(t, "Q3", "5"))).isEqualTo("Q4");
        Resp r = answer(t, "Q4", "BUSINESS");
        assertThat(next(r)).isEqualTo("Q5");
        assertThat(answer(t, "Q6", "EARLY_MORNING").body().get("error")).isEqualTo("QUESTION_NOT_ELIGIBLE");
        assertThat(answer(t, "Q5", " ").status()).isEqualTo(400);
        r = answer(t, "Q5", "A tiffin delivery service for hostel students");
        assertThat(r.body().get("status")).isEqualTo("COMPLETED");
        assertThat(contentIds(r)).containsExactlyInAnyOrder("C_WELCOME", "C_EXAM_PLAN", "C_JEE", "C_BUSINESS");
        assertThat(stage("STU-1001")).isEqualTo("ACTIVE");
        assertThat(answer(t, "Q6", "EARLY_MORNING").status()).isEqualTo(409);
    }

    @Test
    void A16_publishingNewRulesAffectsOnlyNewSessions() throws Exception {
        setClock(DAY + "T18:00");
        enrollAndSubmitForm("STU-1001", null);
        String aarav = loginToken("aarav");
        answer(aarav, "Q1", "NO");

        // Invalid draft is rejected at publish with validation errors.
        List<QuestionDef> bad = new ArrayList<>(Definition.defaults().questions());
        bad.set(0, new QuestionDef("Q1", "Exam?", "CHOICE", List.of("YES", "NO"), null, null, 1, "Q2 = JEE"));
        bad.add(new QuestionDef("Q7", "Unknown ref", "CHOICE", List.of("A", "B"), null, null, 7, "Q42 = A"));
        admin(put("/api/admin/question-versions/draft").contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsBytes(new Definition(bad, Definition.defaults().content()))));
        Resp rejected = admin(post("/api/admin/question-versions/publish"));
        assertThat(rejected.status()).isEqualTo(400);
        assertThat(rejected.body().get("details").toString()).contains("Q1: rule references Q2 which is not asked earlier").contains("unknown question Q42");

        // Valid draft: new always-eligible question Q7.
        List<QuestionDef> good = new ArrayList<>(Definition.defaults().questions());
        good.add(new QuestionDef("Q7", "Do you play a sport?", "CHOICE", List.of("YES", "NO"), null, null, 7, ""));
        admin(put("/api/admin/question-versions/draft").contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsBytes(new Definition(good, Definition.defaults().content()))));
        Resp published = admin(post("/api/admin/question-versions/publish"));
        assertThat(published.status()).isEqualTo(200);
        int v2 = (int) published.body().get("id");

        // Existing session stays on v1: completes without Q7.
        Resp r = answer(aarav, "Q4", "HEALTH");
        assertThat(r.body().get("status")).isEqualTo("COMPLETED");
        assertThat(r.body().get("versionId")).isNotEqualTo(v2);

        // A new session pins v2 and is asked Q7.
        enrollAndSubmitForm("STU-1002", null);
        String diya = loginToken("diya");
        assertThat(questionnaire(diya).body().get("versionId")).isEqualTo(v2);
        answer(diya, "Q1", "NO");
        assertThat(next(answer(diya, "Q4", "HEALTH"))).isEqualTo("Q7");
        assertThat(answer(diya, "Q7", "YES").body().get("status")).isEqualTo("COMPLETED");
    }
}
