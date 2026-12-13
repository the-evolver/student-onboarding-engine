package com.studentonboarding;

import com.studentonboarding.common.AppClock;
import com.studentonboarding.demo.DemoService;
import com.studentonboarding.scheduler.Worker;
import org.junit.jupiter.api.Test;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.jdbc.core.simple.JdbcClient;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A21/A25: start the full application, create pending work, CLOSE the application context, start a fresh
 * one against the same PostgreSQL database, and verify durable state and exactly-once execution.
 */
class RestartIT {
    private static final ZoneId IST = ZoneId.of("Asia/Kolkata");

    private ConfigurableApplicationContext start() {
        return new SpringApplicationBuilder(OnboardingApplication.class)
                .profiles("test")
                .run("--server.port=0");
    }

    private static Instant ist(String s) { return LocalDateTime.parse(s).atZone(IST).toInstant(); }

    @Test
    void A21_A25_pendingJobsAndHistorySurviveRestart() throws Exception {
        UUID aarav;
        Instant stageEnteredAt;
        long notificationsBefore;
        try (ConfigurableApplicationContext app = start()) {
            app.getBean(DemoService.class).reset("test");
            AppClock clock = app.getBean(AppClock.class);
            clock.resetTo(ist("2026-03-10T18:00"));
            JdbcClient jdbc = app.getBean(JdbcClient.class);
            aarav = jdbc.sql("select id from student where enrollment_code = 'STU-1001'").query(UUID.class).single();
            app.getBean(com.studentonboarding.enrollment.EnrollmentService.class).enrollFromPayment("evt-r", "pay-r", "STU-1001", "STANDARD", "h");
            app.getBean(Worker.class).runDue();
            stageEnteredAt = jdbc.sql("select stage_entered_at from student where id = :id").param("id", aarav)
                    .query((rs, n) -> rs.getObject(1, java.time.OffsetDateTime.class).toInstant()).single();
            notificationsBefore = jdbc.sql("select count(*) from notification").query(Long.class).single();
            assertThat(jdbc.sql("select count(*) from scheduled_job where status = 'PENDING'").query(Long.class).single()).isEqualTo(1);
        }   // <- "process" stops

        try (ConfigurableApplicationContext app = start()) {
            AppClock clock = app.getBean(AppClock.class);
            JdbcClient jdbc = app.getBean(JdbcClient.class);
            // Demo clock persisted across the restart.
            assertThat(clock.now()).isEqualTo(ist("2026-03-10T18:00"));
            assertThat(jdbc.sql("select stage from student where id = :id").param("id", aarav).query(String.class).single()).isEqualTo("WAITING_PARENT_FORM");
            assertThat(jdbc.sql("select stage_entered_at from student where id = :id").param("id", aarav)
                    .query((rs, n) -> rs.getObject(1, java.time.OffsetDateTime.class).toInstant()).single()).isEqualTo(stageEnteredAt);
            assertThat(jdbc.sql("select count(*) from notification").query(Long.class).single()).isEqualTo(notificationsBefore);
            assertThat(jdbc.sql("select count(*) from stage_history where student_id = :id").param("id", aarav).query(Long.class).single()).isEqualTo(1);

            app.getBean(DemoService.class).advance(null, "2026-03-11T08:00", true, "test");
            app.getBean(Worker.class).runDue();
            assertThat(jdbc.sql("select count(*) from notification where purpose = 'FORM_REMINDER'").query(Long.class).single()).isEqualTo(3);
            assertThat(jdbc.sql("select count(*) from mock_provider_message where idempotency_key like '%ROUND:1%'").query(Long.class).single()).isEqualTo(3);
        }

        try (ConfigurableApplicationContext app = start()) {
            // Questionnaire progress persists too.
            JdbcClient jdbc = app.getBean(JdbcClient.class);
            assertThat(jdbc.sql("select count(*) from notification where purpose = 'FORM_REMINDER'").query(Long.class).single()).isEqualTo(3);
            assertThat(jdbc.sql("select count(*) from scheduled_job where status = 'PENDING'").query(Long.class).single()).isEqualTo(1);
        }
    }
}
