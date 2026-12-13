package com.studentonboarding.policy;

import com.fasterxml.jackson.annotation.JsonIgnore;

import java.time.Duration;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;

/**
 * Operational policy. Stored as versioned JSON in policy_version; every save creates a new version.
 * Channel order is per recipient role; the first channel with an available destination is used,
 * later channels are fallbacks. Parents additionally always get EMAIL for parent-form messages.
 */
public record Policy(
        String timezone,
        String windowStart,
        String windowEnd,
        int reminderIntervalMinutes,
        int maxReminderRounds,
        int tokenValidityDays,
        int stuckThresholdHours,
        List<Integer> retryBackoffMinutes,
        Map<String, List<String>> channelOrder,
        String apkUrl,
        boolean apkIsPlaceholder,
        Engagement engagement,
        Map<String, String> templates) {

    public record Engagement(boolean enabled, String dailyLogCheckTime, int parentDelayMinutes) {}

    @JsonIgnore public ZoneId zone() { return ZoneId.of(timezone); }
    @JsonIgnore public LocalTime start() { return LocalTime.parse(windowStart); }
    @JsonIgnore public LocalTime end() { return LocalTime.parse(windowEnd); }
    @JsonIgnore public Duration reminderInterval() { return Duration.ofMinutes(reminderIntervalMinutes); }

    @JsonIgnore public QuietHours quietHours() { return new QuietHours(zone(), start(), end()); }

    public static Policy defaults() {
        return new Policy(
                "Asia/Kolkata", "08:00", "20:00",
                240, 3, 7, 24,
                List.of(1, 5, 15),
                Map.of("PARENT", List.of("WHATSAPP", "SMS", "EMAIL"),
                        "STUDENT", List.of("SMS", "WHATSAPP"),
                        "CRO", List.of("EMAIL", "SMS")),
                "https://example.invalid/demo-placeholder.apk", true,
                new Engagement(true, "18:00", 240),
                Templates.defaults());
    }
}
