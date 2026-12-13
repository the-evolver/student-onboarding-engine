package com.studentonboarding.notify;

import com.studentonboarding.common.AppClock;
import com.studentonboarding.common.Db;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Mock vendor with its OWN durable state (mock_provider_message), keyed by idempotency key. Nothing
 * leaves the machine. Failure rules (mock_failure_rule) simulate transient errors, invalid numbers,
 * email bounces and "timeout after acceptance" (the crash-recovery case).
 */
@Component
public class MockProvider implements MessagingProvider {
    private static final Pattern PHONE = Pattern.compile("^\\+[1-9][0-9]{9,14}$");
    private static final Pattern EMAIL = Pattern.compile("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$");

    private final JdbcClient jdbc;
    private final AppClock clock;
    private final TransactionTemplate tx;

    public MockProvider(JdbcClient jdbc, AppClock clock, PlatformTransactionManager tm) {
        this.jdbc = jdbc;
        this.clock = clock;
        this.tx = new TransactionTemplate(tm);
        this.tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    private enum Outcome { ACCEPTED, TRANSIENT, INVALID, TIMEOUT_AFTER_ACCEPT }

    @Override
    public Receipt send(String key, Channel channel, String destination, String body) throws ProviderException {
        Outcome outcome = tx.execute(status -> {
            if (lookupRow(key).isPresent()) return Outcome.ACCEPTED;          // idempotent replay
            String mode = consumeRule(destination, channel);
            if ("TRANSIENT".equals(mode)) return Outcome.TRANSIENT;
            boolean valid = channel == Channel.EMAIL ? EMAIL.matcher(destination).matches() : PHONE.matcher(destination).matches();
            if (!valid || "INVALID_DESTINATION".equals(mode)) return Outcome.INVALID;
            jdbc.sql("""
                    insert into mock_provider_message(idempotency_key, provider_message_id, channel, destination, body, status, accepted_at)
                    values (:k, :pid, :c, :d, :b, :st, :now)
                    """).param("k", key).param("pid", "mock-" + UUID.randomUUID()).param("c", channel.name())
                    .param("d", destination).param("b", body).param("st", "BOUNCE".equals(mode) ? "BOUNCE_PENDING" : "ACCEPTED")
                    .param("now", Db.ts(clock.now())).update();
            return "TIMEOUT_AFTER_ACCEPT".equals(mode) ? Outcome.TIMEOUT_AFTER_ACCEPT : Outcome.ACCEPTED;
        });
        return switch (outcome) {
            case ACCEPTED -> lookupRow(key).orElseThrow();
            case TRANSIENT -> throw new ProviderException(ProviderException.Kind.TRANSIENT, "PROVIDER_UNAVAILABLE", "Simulated transient provider error");
            case INVALID -> {
                boolean malformed = channel == Channel.EMAIL ? !EMAIL.matcher(destination).matches() : !PHONE.matcher(destination).matches();
                String code = channel == Channel.EMAIL ? "INVALID_EMAIL"
                        : malformed ? "INVALID_NUMBER" : "NOT_ON_" + channel;   // e.g. number exists but has no WhatsApp
                throw new ProviderException(ProviderException.Kind.PERMANENT, code, "Destination rejected by provider");
            }
            case TIMEOUT_AFTER_ACCEPT -> throw new ProviderException(ProviderException.Kind.TIMEOUT, "TIMEOUT", "Simulated timeout after the provider accepted the message");
        };
    }

    /**
     * Delivery-receipt lookup. The mock "delivers" on the first lookup after acceptance: ACCEPTED becomes
     * DELIVERED, and a message accepted under a BOUNCE rule becomes BOUNCED (bounces arrive asynchronously).
     */
    @Override
    public Optional<Receipt> lookup(String key) {
        return tx.execute(status -> {
            jdbc.sql("""
                    update mock_provider_message
                    set status = case when status = 'ACCEPTED' then 'DELIVERED' else 'BOUNCED' end,
                        delivered_at = case when status = 'ACCEPTED' then cast(:now as timestamptz) else null end
                    where idempotency_key = :k and status in ('ACCEPTED', 'BOUNCE_PENDING')
                    """).param("now", Db.ts(clock.now())).param("k", key).update();
            return lookupRow(key);
        });
    }

    private Optional<Receipt> lookupRow(String key) {
        return jdbc.sql("select provider_message_id, status, accepted_at, delivered_at from mock_provider_message where idempotency_key = :k")
                .param("k", key)
                .query((rs, n) -> new Receipt(rs.getString("provider_message_id"), rs.getString("status"),
                        Db.inst(rs, "accepted_at"), Db.inst(rs, "delivered_at")))
                .optional();
    }

    /** Finds the oldest matching rule (destination or '*', channel or any), decrements its counter, returns its mode. */
    private String consumeRule(String destination, Channel channel) {
        Optional<Object[]> rule = jdbc.sql("""
                select id, mode from mock_failure_rule
                where (lower(destination) = lower(:d) or destination = '*') and (channel is null or channel = :c)
                  and (remaining is null or remaining > 0)
                order by created_at limit 1 for update
                """).param("d", destination).param("c", channel.name())
                .query((rs, n) -> new Object[]{rs.getObject("id", UUID.class), rs.getString("mode")}).optional();
        if (rule.isEmpty()) return null;
        jdbc.sql("update mock_failure_rule set remaining = remaining - 1 where id = :id and remaining is not null")
                .param("id", rule.get()[0]).update();
        return (String) rule.get()[1];
    }
}
