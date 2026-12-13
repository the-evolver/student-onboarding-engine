package com.studentonboarding.policy;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.studentonboarding.common.ApiException;
import com.studentonboarding.common.AppClock;
import com.studentonboarding.common.Db;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Service
public class PolicyService {
    public record Versioned(int version, Policy policy) {}

    private final JdbcClient jdbc;
    private final ObjectMapper json;
    private final AppClock clock;

    public PolicyService(JdbcClient jdbc, ObjectMapper json, AppClock clock) {
        this.jdbc = jdbc;
        this.json = json;
        this.clock = clock;
    }

    /** Always read from the DB so every dispatch sees the latest committed policy. */
    public Versioned current() {
        return jdbc.sql("select version, policy::text as p from policy_version order by version desc limit 1")
                .query((rs, n) -> new Versioned(rs.getInt("version"), parse(rs.getString("p"))))
                .optional()
                .orElseGet(this::insertDefaults);
    }

    private synchronized Versioned insertDefaults() {
        jdbc.sql("insert into policy_version(version, policy, created_by, created_at) values (1, cast(:p as jsonb), 'system', :t) on conflict do nothing")
                .param("p", write(Policy.defaults())).param("t", Db.ts(clock.now())).update();
        return current();
    }

    @Transactional
    public Versioned save(Policy p, String actor) {
        List<String> errors = PolicyValidator.validate(p);
        if (!errors.isEmpty()) throw new PolicyInvalidException(errors);
        int next = current().version() + 1;
        jdbc.sql("insert into policy_version(version, policy, created_by, created_at) values (:v, cast(:p as jsonb), :a, :t)")
                .param("v", next).param("p", write(p)).param("a", actor).param("t", Db.ts(clock.now())).update();
        return new Versioned(next, p);
    }

    public void resetToDefaults() {
        jdbc.sql("delete from policy_version").update();
        insertDefaults();
    }

    private Policy parse(String s) {
        try { return json.readValue(s, Policy.class); } catch (JsonProcessingException e) { throw new IllegalStateException(e); }
    }

    private String write(Policy p) {
        try { return json.writeValueAsString(p); } catch (JsonProcessingException e) { throw new IllegalStateException(e); }
    }

    public static class PolicyInvalidException extends ApiException {
        private final List<String> errors;
        public PolicyInvalidException(List<String> errors) {
            super(HttpStatus.BAD_REQUEST, "POLICY_INVALID", "Policy is invalid: " + String.join("; ", errors));
            this.errors = errors;
        }
        @Override public Object details() { return errors; }
    }
}
