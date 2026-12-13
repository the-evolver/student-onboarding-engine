package com.studentonboarding.policy;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Template keys are PURPOSE.ROLE. Only whitelisted placeholders render; unknown placeholders are
 * rejected when the policy is saved. Teen-sensitive data (full name, answers, phone) is never offered.
 */
public final class Templates {
    private Templates() {}

    public static final Pattern PLACEHOLDER = Pattern.compile("\\{\\{\\s*([a-zA-Z]+)\\s*}}");

    public static final Set<String> ALLOWED = Set.of(
            "parentName", "studentFirstName", "croName", "croPhone", "link", "apkLink",
            "reminderRound", "stageAgeHours", "enrollmentCode", "stageLabel", "attempts", "date");

    public static final Set<String> REQUIRED_KEYS = Set.of(
            "FORM_INVITE.PARENT", "FORM_INVITE.CRO", "FORM_REMINDER.PARENT", "FORM_REMINDER.CRO",
            "APK_INVITE.PARENT", "APK_INVITE.STUDENT", "APK_REMINDER.PARENT", "APK_REMINDER.STUDENT",
            "APK_REMINDER.CRO", "ESCALATION.CRO", "LOG_NUDGE.STUDENT", "LOG_NUDGE.PARENT");

    public static Map<String, String> defaults() {
        Map<String, String> t = new LinkedHashMap<>();
        t.put("FORM_INVITE.PARENT", "Hi {{parentName}}, welcome! Please complete {{studentFirstName}}'s onboarding form: {{link}}");
        t.put("FORM_INVITE.CRO", "New enrollment {{enrollmentCode}} ({{studentFirstName}}). Parent onboarding invitation sent.");
        t.put("FORM_REMINDER.PARENT", "Reminder: {{studentFirstName}}'s onboarding form is still pending: {{link}} Questions? Call {{croName}} at {{croPhone}}.");
        t.put("FORM_REMINDER.CRO", "Reminder {{reminderRound}} sent for {{enrollmentCode}}; parent form pending {{stageAgeHours}}h.");
        t.put("APK_INVITE.PARENT", "Thanks {{parentName}}! {{studentFirstName}} can now install the app: {{apkLink}}");
        t.put("APK_INVITE.STUDENT", "Hi {{studentFirstName}}! Install the app and log in to get started: {{apkLink}}");
        t.put("APK_REMINDER.PARENT", "Reminder: {{studentFirstName}} has not logged in to the app yet. Install: {{apkLink}}");
        t.put("APK_REMINDER.STUDENT", "Hi {{studentFirstName}}, your app is waiting! Install and log in: {{apkLink}}");
        t.put("APK_REMINDER.CRO", "Reminder {{reminderRound}} for {{enrollmentCode}}: no first login after {{stageAgeHours}}h.");
        t.put("ESCALATION.CRO", "ESCALATION {{enrollmentCode}}: stuck in '{{stageLabel}}' for {{stageAgeHours}}h after {{attempts}} reminder rounds. Please call the family.");
        t.put("LOG_NUDGE.STUDENT", "Hi {{studentFirstName}}, don't forget today's study log ({{date}}).");
        t.put("LOG_NUDGE.PARENT", "{{studentFirstName}} has not submitted the study log for {{date}} yet.");
        return t;
    }

    public static Set<String> unknownPlaceholders(String template) {
        Set<String> unknown = new TreeSet<>();
        Matcher m = PLACEHOLDER.matcher(template);
        while (m.find()) if (!ALLOWED.contains(m.group(1))) unknown.add(m.group(1));
        return unknown;
    }

    public static String render(String template, Map<String, String> values) {
        Matcher m = PLACEHOLDER.matcher(template);
        StringBuilder sb = new StringBuilder();
        while (m.find()) {
            String v = values.getOrDefault(m.group(1), "");
            m.appendReplacement(sb, Matcher.quoteReplacement(v == null ? "" : v));
        }
        m.appendTail(sb);
        return sb.toString();
    }
}
