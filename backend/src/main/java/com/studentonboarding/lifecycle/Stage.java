package com.studentonboarding.lifecycle;

/**
 * Lifecycle. PROSPECT = seeded, not yet enrolled. Pause and escalation are flags/issues, not stages.
 * Stage 1 (trigger) creates WAITING_PARENT_FORM; stages 2-3 share it; 4 = WAITING_FIRST_LOGIN;
 * 5 = QUESTIONNAIRE; 6 (engagement) operates on ACTIVE.
 */
public enum Stage {
    PROSPECT("Not enrolled"),
    WAITING_PARENT_FORM("Waiting for parent form"),
    WAITING_FIRST_LOGIN("Waiting for first app login"),
    QUESTIONNAIRE("Questionnaire in progress"),
    ACTIVE("Active");

    public final String label;
    Stage(String label) { this.label = label; }

    public boolean isWaiting() { return this == WAITING_PARENT_FORM || this == WAITING_FIRST_LOGIN; }
}
