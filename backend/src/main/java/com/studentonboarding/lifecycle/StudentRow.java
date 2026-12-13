package com.studentonboarding.lifecycle;

import java.time.Instant;
import java.util.UUID;

public record StudentRow(
        UUID id, String enrollmentCode, String name, UUID parentId, UUID croId, String studentPhone,
        Stage stage, Instant stageEnteredAt, Instant pausedAt, Instant firstLoginAt, Instant onboardedAt,
        String apkCode, String loginId, int version) {

    public boolean paused() { return pausedAt != null; }

    public String firstName() {
        String n = name == null ? "" : name.trim();
        int sp = n.indexOf(' ');
        return sp > 0 ? n.substring(0, sp) : n;
    }
}
