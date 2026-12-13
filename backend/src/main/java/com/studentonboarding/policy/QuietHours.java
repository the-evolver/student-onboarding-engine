package com.studentonboarding.policy;

import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;

/**
 * Allowed send window [start, end) evaluated in the policy timezone (never the server timezone).
 * Before opening -> same day's opening; at/after closing -> next day's opening.
 */
public record QuietHours(ZoneId zone, LocalTime start, LocalTime end) {

    public boolean isAllowed(Instant t) {
        LocalTime lt = t.atZone(zone).toLocalTime();
        return !lt.isBefore(start) && lt.isBefore(end);
    }

    public Instant nextAllowed(Instant t) {
        ZonedDateTime z = t.atZone(zone);
        LocalTime lt = z.toLocalTime();
        if (lt.isBefore(start)) {
            return z.toLocalDate().atTime(start).atZone(zone).toInstant();
        }
        if (!lt.isBefore(end)) {
            return z.toLocalDate().plusDays(1).atTime(start).atZone(zone).toInstant();
        }
        return t;
    }
}
