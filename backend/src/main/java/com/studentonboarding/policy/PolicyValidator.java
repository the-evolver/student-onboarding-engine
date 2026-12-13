package com.studentonboarding.policy;

import java.net.URI;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class PolicyValidator {
    private PolicyValidator() {}

    private static final Set<String> CHANNELS = Set.of("SMS", "WHATSAPP", "EMAIL");
    private static final Set<String> ROLES = Set.of("PARENT", "STUDENT", "CRO");

    public static List<String> validate(Policy p) {
        List<String> e = new ArrayList<>();
        try { ZoneId.of(p.timezone()); } catch (Exception ex) { e.add("timezone: unknown zone '" + p.timezone() + "'"); }
        LocalTime s = null, en = null;
        try { s = LocalTime.parse(p.windowStart()); } catch (Exception ex) { e.add("windowStart: use HH:mm"); }
        try { en = LocalTime.parse(p.windowEnd()); } catch (Exception ex) { e.add("windowEnd: use HH:mm"); }
        if (s != null && en != null && !s.isBefore(en)) e.add("windowStart must be before windowEnd (overnight windows are not supported in v1)");
        if (p.reminderIntervalMinutes() < 15 || p.reminderIntervalMinutes() > 7 * 24 * 60) e.add("reminderIntervalMinutes must be between 15 and 10080");
        if (p.maxReminderRounds() < 0 || p.maxReminderRounds() > 20) e.add("maxReminderRounds must be between 0 and 20");
        if (p.tokenValidityDays() < 1 || p.tokenValidityDays() > 30) e.add("tokenValidityDays must be between 1 and 30");
        if (p.stuckThresholdHours() < 1 || p.stuckThresholdHours() > 24 * 30) e.add("stuckThresholdHours must be between 1 and 720");
        if (p.retryBackoffMinutes() == null || p.retryBackoffMinutes().isEmpty() || p.retryBackoffMinutes().size() > 10
                || p.retryBackoffMinutes().stream().anyMatch(m -> m == null || m < 1 || m > 1440)) {
            e.add("retryBackoffMinutes must be 1-10 values between 1 and 1440");
        }
        if (p.channelOrder() == null || !p.channelOrder().keySet().equals(ROLES)) {
            e.add("channelOrder must define PARENT, STUDENT and CRO");
        } else {
            for (Map.Entry<String, List<String>> en2 : p.channelOrder().entrySet()) {
                List<String> chans = en2.getValue();
                if (chans == null || chans.isEmpty()) { e.add("channelOrder." + en2.getKey() + " must not be empty"); continue; }
                if (!CHANNELS.containsAll(chans)) e.add("channelOrder." + en2.getKey() + ": channels must be SMS, WHATSAPP or EMAIL");
                if (new HashSet<>(chans).size() != chans.size()) e.add("channelOrder." + en2.getKey() + ": duplicate channel");
            }
            List<String> student = p.channelOrder().get("STUDENT");
            if (student != null && student.contains("EMAIL")) e.add("channelOrder.STUDENT: students have no email on file; use SMS/WHATSAPP");
        }
        try {
            URI u = URI.create(p.apkUrl() == null ? "" : p.apkUrl());
            if (u.getScheme() == null || !(u.getScheme().equals("https") || u.getScheme().equals("http"))) e.add("apkUrl must be an http(s) URL");
        } catch (Exception ex) { e.add("apkUrl is not a valid URL"); }
        if (p.engagement() == null) e.add("engagement section required");
        else {
            try { LocalTime.parse(p.engagement().dailyLogCheckTime()); } catch (Exception ex) { e.add("engagement.dailyLogCheckTime: use HH:mm"); }
            if (p.engagement().parentDelayMinutes() < 0 || p.engagement().parentDelayMinutes() > 24 * 60) e.add("engagement.parentDelayMinutes must be 0-1440");
        }
        if (p.templates() == null) e.add("templates required");
        else {
            for (String k : Templates.REQUIRED_KEYS) {
                String t = p.templates().get(k);
                if (t == null || t.isBlank()) e.add("templates." + k + " is required");
                else if (t.length() > 1000) e.add("templates." + k + " is too long (max 1000)");
                else {
                    Set<String> unknown = Templates.unknownPlaceholders(t);
                    if (!unknown.isEmpty()) e.add("templates." + k + ": unknown placeholder(s) " + unknown + "; allowed " + new java.util.TreeSet<>(Templates.ALLOWED));
                }
            }
            for (String k : p.templates().keySet()) if (!Templates.REQUIRED_KEYS.contains(k)) e.add("templates." + k + " is not a known template key");
            String fi = p.templates().get("FORM_INVITE.PARENT");
            if (fi != null && !fi.contains("{{link}}")) e.add("templates.FORM_INVITE.PARENT must contain {{link}}");
            String ap = p.templates().get("APK_INVITE.PARENT");
            if (ap != null && !ap.contains("{{apkLink}}")) e.add("templates.APK_INVITE.PARENT must contain {{apkLink}}");
        }
        return e;
    }
}
