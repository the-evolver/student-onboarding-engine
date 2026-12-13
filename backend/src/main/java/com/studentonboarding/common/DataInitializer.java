package com.studentonboarding.common;

import com.studentonboarding.demo.DemoService;
import com.studentonboarding.policy.PolicyService;
import com.studentonboarding.questionnaire.QuestionVersionService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

/** Ensures default policy, the v1 question set and the admin user exist; seeds the demo scenario on first boot. */
@Component
public class DataInitializer implements ApplicationRunner {
    private static final Logger log = LoggerFactory.getLogger(DataInitializer.class);

    private final PolicyService policy;
    private final QuestionVersionService versions;
    private final JdbcClient jdbc;
    private final PasswordEncoder encoder;
    private final AppProperties props;
    private final AppClock clock;
    private final DemoService demo;

    public DataInitializer(PolicyService policy, QuestionVersionService versions, JdbcClient jdbc, PasswordEncoder encoder,
                           AppProperties props, AppClock clock, DemoService demo) {
        this.policy = policy;
        this.versions = versions;
        this.jdbc = jdbc;
        this.encoder = encoder;
        this.props = props;
        this.clock = clock;
        this.demo = demo;
    }

    @Override
    public void run(ApplicationArguments args) {
        policy.current();
        versions.seedIfEmpty();
        jdbc.sql("""
                insert into admin_user(username, password_hash, role) values (:u, :h, 'ADMIN')
                on conflict (username) do update set password_hash = excluded.password_hash
                """).param("u", props.admin().username()).param("h", encoder.encode(props.admin().password())).update();
        if (clock.isDemo() && jdbc.sql("select count(*) from student").query(Integer.class).single() == 0) {
            demo.reset("system");
            clock.reload();
            log.info("Seeded synthetic demo scenario; demo clock set to {}", clock.now());
        }
    }
}
