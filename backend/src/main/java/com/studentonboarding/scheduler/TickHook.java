package com.studentonboarding.scheduler;

/** Periodic work run by the worker after processing due jobs (stuck detection, engagement planning). */
public interface TickHook {
    int onTick();
}
