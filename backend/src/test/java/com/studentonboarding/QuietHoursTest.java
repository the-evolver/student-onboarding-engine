package com.studentonboarding;

import com.studentonboarding.policy.QuietHours;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.TimeZone;

import static org.assertj.core.api.Assertions.assertThat;

/** A05/A06 (pure): window [08:00, 20:00) evaluated in IST regardless of the JVM timezone. */
class QuietHoursTest {
    private static final ZoneId IST = ZoneId.of("Asia/Kolkata");
    private final QuietHours q = new QuietHours(IST, LocalTime.of(8, 0), LocalTime.of(20, 0));

    private static Instant ist(String s) { return LocalDateTime.parse(s).atZone(IST).toInstant(); }

    @Test
    void jvmTimezoneIsNotIst() {
        assertThat(TimeZone.getDefault().getID()).isNotEqualTo("Asia/Kolkata");
    }

    @Test
    void insideWindowIsUnchanged() {
        assertThat(q.nextAllowed(ist("2026-03-10T18:00"))).isEqualTo(ist("2026-03-10T18:00"));
        assertThat(q.nextAllowed(ist("2026-03-10T08:00"))).isEqualTo(ist("2026-03-10T08:00"));
        assertThat(q.nextAllowed(ist("2026-03-10T19:59:59"))).isEqualTo(ist("2026-03-10T19:59:59"));
    }

    @Test
    void exactlyTwentyHundredDefersToNextMorning() {
        assertThat(q.isAllowed(ist("2026-03-10T20:00"))).isFalse();
        assertThat(q.nextAllowed(ist("2026-03-10T20:00"))).isEqualTo(ist("2026-03-11T08:00"));
    }

    @Test
    void nightAndEarlyMorningDefer() {
        assertThat(q.nextAllowed(ist("2026-03-10T22:00"))).isEqualTo(ist("2026-03-11T08:00"));
        assertThat(q.nextAllowed(ist("2026-03-11T07:59"))).isEqualTo(ist("2026-03-11T08:00"));
        assertThat(q.nextAllowed(ist("2026-03-11T00:00"))).isEqualTo(ist("2026-03-11T08:00"));
    }

    @Test
    void utcMidnightIsIstMorning() {
        // 02:30 UTC = 08:00 IST: allowed, even though it is the middle of the night in the JVM zone.
        assertThat(q.isAllowed(Instant.parse("2026-03-11T02:30:00Z"))).isTrue();
        assertThat(q.isAllowed(Instant.parse("2026-03-11T02:29:00Z"))).isFalse();
    }
}
