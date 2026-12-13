package com.studentonboarding.scheduler;

import com.studentonboarding.lifecycle.StudentRow;

/** Handles one job kind. Called inside a transaction holding the student row lock and the job row lock. */
public interface JobHandler {
    boolean supports(String kind);

    void handle(StudentRow lockedStudent, JobRow job);
}
