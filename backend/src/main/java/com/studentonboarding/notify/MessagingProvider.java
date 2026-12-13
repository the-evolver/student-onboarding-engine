package com.studentonboarding.notify;

import java.time.Instant;
import java.util.Optional;

/**
 * Adapter boundary for SMS/WhatsApp/email vendors. Implementations must treat idempotencyKey as the
 * dedupe key: repeating send() with the same key returns the original receipt. A vendor without
 * idempotency or status lookup cannot give exactly-once delivery; such outcomes are recorded UNKNOWN.
 */
public interface MessagingProvider {

    Receipt send(String idempotencyKey, Channel channel, String destination, String body) throws ProviderException;

    /** Delivery status lookup / reconciliation by idempotency key. */
    Optional<Receipt> lookup(String idempotencyKey);

    record Receipt(String providerMessageId, String status, Instant acceptedAt, Instant deliveredAt) {
        public boolean delivered() { return "DELIVERED".equals(status); }
        public boolean bounced() { return "BOUNCED".equals(status); }
    }

    class ProviderException extends Exception {
        public enum Kind { TRANSIENT, PERMANENT, TIMEOUT }
        private final Kind kind;
        private final String code;

        public ProviderException(Kind kind, String code, String message) {
            super(message);
            this.kind = kind;
            this.code = code;
        }

        public Kind kind() { return kind; }
        public String code() { return code; }
    }
}
