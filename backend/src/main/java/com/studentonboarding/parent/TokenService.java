package com.studentonboarding.parent;

import com.studentonboarding.common.AppClock;
import com.studentonboarding.common.AppProperties;
import com.studentonboarding.common.Db;
import com.studentonboarding.common.Hashing;
import com.studentonboarding.policy.PolicyService;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/**
 * Parent onboarding tokens: 32 random bytes, only the SHA-256 hash is used for lookup, one live
 * token per student (partial unique index). Expired tokens are revoked and rotated on the next send.
 */
@Service
public class TokenService {
    public record TokenRow(UUID id, UUID studentId, Instant expiresAt, Instant consumedAt, Instant revokedAt, String ciphertext) {}

    private final JdbcClient jdbc;
    private final AppClock clock;
    private final TokenCipher cipher;
    private final PolicyService policy;
    private final String baseUrl;

    public TokenService(JdbcClient jdbc, AppClock clock, TokenCipher cipher, PolicyService policy, AppProperties props) {
        this.jdbc = jdbc;
        this.clock = clock;
        this.cipher = cipher;
        this.policy = policy;
        this.baseUrl = props.publicBaseUrl();
    }

    /** Returns the live, unexpired token for the student, rotating (revoke + create) if needed. */
    @Transactional(propagation = Propagation.MANDATORY)
    public UUID ensureLiveToken(UUID studentId) {
        Instant now = clock.now();
        Optional<TokenRow> live = liveToken(studentId);
        if (live.isPresent() && live.get().expiresAt().isAfter(now)) return live.get().id();
        live.ifPresent(t -> jdbc.sql("update onboarding_token set revoked_at = :now where id = :id")
                .param("now", Db.ts(now)).param("id", t.id()).update());
        String raw = Hashing.randomToken(32);
        UUID id = UUID.randomUUID();
        jdbc.sql("""
                insert into onboarding_token(id, student_id, token_hash, token_ciphertext, expires_at, created_at)
                values (:id, :s, :h, :c, :e, :now)
                """).param("id", id).param("s", studentId).param("h", Hashing.sha256Hex(raw))
                .param("c", cipher.encrypt(raw))
                .param("e", Db.ts(now.plus(Duration.ofDays(policy.current().policy().tokenValidityDays()))))
                .param("now", Db.ts(now)).update();
        return id;
    }

    public Optional<TokenRow> liveToken(UUID studentId) {
        return jdbc.sql("""
                select id, student_id, expires_at, consumed_at, revoked_at, token_ciphertext from onboarding_token
                where student_id = :s and consumed_at is null and revoked_at is null
                """).param("s", studentId).query((rs, n) -> map(rs)).optional();
    }

    /** Lock the token row by the hash of the presented raw token. */
    public Optional<TokenRow> lockByRawToken(String raw) {
        return jdbc.sql("""
                select id, student_id, expires_at, consumed_at, revoked_at, token_ciphertext from onboarding_token
                where token_hash = :h for update
                """).param("h", Hashing.sha256Hex(raw)).query((rs, n) -> map(rs)).optional();
    }

    public Optional<TokenRow> findByRawToken(String raw) {
        return jdbc.sql("""
                select id, student_id, expires_at, consumed_at, revoked_at, token_ciphertext from onboarding_token
                where token_hash = :h
                """).param("h", Hashing.sha256Hex(raw)).query((rs, n) -> map(rs)).optional();
    }

    public void consume(UUID tokenId) {
        jdbc.sql("update onboarding_token set consumed_at = :now where id = :id")
                .param("now", Db.ts(clock.now())).param("id", tokenId).update();
    }

    /** The link for the student's current live token, or empty if none (e.g. form already submitted). */
    public Optional<String> currentLink(UUID studentId) {
        return liveToken(studentId).map(t -> baseUrl + "/onboard/" + cipher.decrypt(t.ciphertext()));
    }

    private static TokenRow map(java.sql.ResultSet rs) throws java.sql.SQLException {
        return new TokenRow(rs.getObject("id", UUID.class), rs.getObject("student_id", UUID.class),
                Db.inst(rs, "expires_at"), Db.inst(rs, "consumed_at"), Db.inst(rs, "revoked_at"), rs.getString("token_ciphertext"));
    }
}
