package com.studentonboarding.scheduler;

import com.studentonboarding.common.AppClock;
import com.studentonboarding.lifecycle.StudentRepository;
import com.studentonboarding.lifecycle.StudentRow;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

/** Runs a job handler under the student lock, then the job lock (same order as lifecycle changes). */
@Component
public class JobProcessor {
    private final JobRepository jobs;
    private final StudentRepository students;
    private final List<JobHandler> handlers;
    private final AppClock clock;

    public JobProcessor(JobRepository jobs, StudentRepository students, List<JobHandler> handlers, AppClock clock) {
        this.jobs = jobs;
        this.students = students;
        this.handlers = handlers;
        this.clock = clock;
    }

    @Transactional
    public void process(UUID jobId, String owner) {
        JobRow j0 = jobs.find(jobId).orElse(null);
        if (j0 == null) return;
        StudentRow s = students.lock(j0.studentId());
        JobRow j = jobs.lock(jobId);
        if (!"RUNNING".equals(j.status()) || !owner.equals(j.leaseOwner())) return;  // lost lease / cancelled meanwhile
        handler(j.kind()).handle(s, j);
    }

    /** Run a just-created job inside the caller's transaction (caller holds the student lock). */
    @Transactional(propagation = Propagation.MANDATORY)
    public void runInlineIfDue(UUID studentId, JobRow job) {
        if (!"PENDING".equals(job.status()) || job.dueAt().isAfter(clock.now())) return;
        StudentRow s = students.lock(studentId);
        handler(job.kind()).handle(s, jobs.lock(job.id()));
    }

    private JobHandler handler(String kind) {
        return handlers.stream().filter(h -> h.supports(kind)).findFirst()
                .orElseThrow(() -> new IllegalStateException("No handler for job kind " + kind));
    }
}
