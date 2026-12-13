package com.studentonboarding.demo;

import com.studentonboarding.common.AppClock;
import com.studentonboarding.common.Db;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.UUID;

/**
 * Synthetic scenario only (example.test emails, +9199000xxxxx numbers). All students start as PROSPECT
 * with a parent and an assigned CRO; enrollment is then triggered by a simulated payment or a trial.
 */
@Component
public class DemoSeeder {
    public static final String DEMO_STUDENT_PASSWORD = "student123";

    private final JdbcClient jdbc;
    private final AppClock clock;
    private final PasswordEncoder encoder;

    public DemoSeeder(JdbcClient jdbc, AppClock clock, PasswordEncoder encoder) {
        this.jdbc = jdbc;
        this.clock = clock;
        this.encoder = encoder;
    }

    public void seed() {
        Instant now = clock.now();
        UUID asha = cro("Asha Menon (CRO)", "+919900000001", "asha.cro@example.test", now);
        UUID vikram = cro("Vikram Rao (CRO)", "+919900000002", "vikram.cro@example.test", now);
        String hash = encoder.encode(DEMO_STUDENT_PASSWORD);

        UUID neha = parent("Neha Sharma", "+919900000101", "neha.sharma@example.test", now);
        student("STU-1001", "Aarav Sharma", neha, asha, "aarav", hash, now);

        UUID rakesh = parent("Rakesh Patel", "+919900000102", "rakesh.patel@example.test", now);
        student("STU-1002", "Diya Patel", rakesh, asha, "diya", hash, now);

        // Siblings sharing one parent phone: identity is the enrollment code, never the phone.
        UUID pooja = parent("Pooja Verma", "+919900000103", "pooja.verma@example.test", now);
        student("STU-1003", "Ishaan Verma", pooja, vikram, "ishaan", hash, now);
        student("STU-1004", "Anya Verma", pooja, vikram, "anya", hash, now);

        // Contact problems on purpose: malformed phone + an email address that hard-bounces.
        UUID harpreet = parent("Harpreet Singh", "+91990000", "harpreet.singh@bounce.example.test", now);
        student("STU-1005", "Kabir Singh", harpreet, vikram, "kabir", hash, now);
        jdbc.sql("insert into mock_failure_rule(id, destination, channel, mode, remaining, created_at) values (:id, :d, 'EMAIL', 'BOUNCE', null, :now)")
                .param("id", UUID.randomUUID()).param("d", "harpreet.singh@bounce.example.test").param("now", Db.ts(now)).update();

        UUID meera = parent("Meera Iyer", "+919900000106", "meera.iyer@example.test", now);
        student("STU-1006", "Rohan Iyer", meera, asha, "rohan", hash, now);
        jdbc.sql("select setval('enrollment_code_seq', 1006)").query(Long.class).single();
    }

    private UUID cro(String name, String phone, String email, Instant now) {
        UUID id = UUID.randomUUID();
        jdbc.sql("insert into cro(id, name, phone, email, created_at) values (:id, :n, :p, :e, :now)")
                .param("id", id).param("n", name).param("p", phone).param("e", email).param("now", Db.ts(now)).update();
        return id;
    }

    private UUID parent(String name, String phone, String email, Instant now) {
        UUID id = UUID.randomUUID();
        jdbc.sql("insert into parent(id, name, phone, email, created_at) values (:id, :n, :p, :e, :now)")
                .param("id", id).param("n", name).param("p", phone).param("e", email).param("now", Db.ts(now)).update();
        return id;
    }

    public UUID student(String code, String name, UUID parent, UUID cro, String login, String passwordHash, Instant now) {
        UUID id = UUID.randomUUID();
        jdbc.sql("""
                insert into student(id, enrollment_code, name, parent_id, cro_id, stage, login_id, password_hash, created_at)
                values (:id, :c, :n, :p, :cro, 'PROSPECT', :l, :h, :now)""")
                .param("id", id).param("c", code).param("n", name).param("p", parent).param("cro", cro)
                .param("l", login).param("h", passwordHash).param("now", Db.ts(now)).update();
        return id;
    }
}
