package com.studentonboarding;

import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

class EngagementIT extends IntegrationTestBase {

    private void activate() throws Exception {
        setClock(DAY + "T18:00");
        enrollAndSubmitForm("STU-1001", "+919900000201");
        setClock("2026-03-11T09:00");
        String t = loginToken("aarav");
        answer(t, "Q1", "NO");
        answer(t, "Q4", "HEALTH");
        assertThat(stage("STU-1001")).isEqualTo("ACTIVE");
    }

    @Test
    void A26_missingLogNudgesStudentOnceAndLogSubmissionCancelsParentNudge() throws Exception {
        activate();
        worker.runDue();   // planner creates today's 18:00 check
        advanceTo("2026-03-11T18:00");
        assertThat(notifications("STU-1001", "LOG_NUDGE_STUDENT")).hasSize(1)
                .allSatisfy(n -> assertThat(n.get("status")).isEqualTo("DELIVERED"));
        setClock("2026-03-11T19:00");
        String t = loginToken("aarav");
        var r = call(post("/api/student/logs").header("Authorization", "Bearer " + t).contentType(MediaType.APPLICATION_JSON).content("{}"));
        assertThat(r.status()).isEqualTo(200);
        assertThat(r.body().get("cancelledNudges")).isEqualTo(1);
        advanceTo("2026-03-12T09:00");
        assertThat(notifications("STU-1001", "LOG_NUDGE_PARENT")).isEmpty();
        assertThat(notifications("STU-1001", "LOG_NUDGE_STUDENT")).hasSize(1);
    }

    @Test
    void missingLogEscalatesToParentAfterDelayRespectingQuietHours() throws Exception {
        activate();
        worker.runDue();
        advanceTo("2026-03-11T18:00");
        advanceTo("2026-03-11T23:00");
        assertThat(notifications("STU-1001", "LOG_NUDGE_PARENT")).isEmpty();   // 22:00 is inside quiet hours
        advanceTo("2026-03-12T08:00");
        assertThat(notifications("STU-1001", "LOG_NUDGE_PARENT")).hasSize(1);
        assertThat(count("select count(*) from scheduled_job where kind = 'LOG_CHECK' and logical_key like '%2026-03-11:STUDENT'")).isEqualTo(1);
    }
}
