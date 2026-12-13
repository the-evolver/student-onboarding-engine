package com.studentonboarding.notify;

import java.util.List;

/** What a message is for; determines recipients and the template key (templatePrefix.ROLE). */
public enum Purpose {
    FORM_INVITE("FORM_INVITE", List.of(Role.PARENT, Role.CRO), true),
    FORM_REMINDER("FORM_REMINDER", List.of(Role.PARENT, Role.CRO), true),
    APK_INVITE("APK_INVITE", List.of(Role.PARENT, Role.STUDENT), false),
    APK_REMINDER("APK_REMINDER", List.of(Role.PARENT, Role.STUDENT, Role.CRO), false),
    ESCALATION("ESCALATION", List.of(Role.CRO), false),
    /** Admin "resend current step": family only, reuses the invitation templates. */
    MANUAL_FORM_RESEND("FORM_INVITE", List.of(Role.PARENT), true),
    MANUAL_APK_RESEND("APK_INVITE", List.of(Role.PARENT, Role.STUDENT), false),
    LOG_NUDGE_STUDENT("LOG_NUDGE", List.of(Role.STUDENT), false),
    LOG_NUDGE_PARENT("LOG_NUDGE", List.of(Role.PARENT), false);

    public final String templatePrefix;
    public final List<Role> roles;
    /** Parent-form messages go to the parent's mobile AND email. */
    public final boolean parentAlsoEmail;

    Purpose(String templatePrefix, List<Role> roles, boolean parentAlsoEmail) {
        this.templatePrefix = templatePrefix;
        this.roles = roles;
        this.parentAlsoEmail = parentAlsoEmail;
    }
}
