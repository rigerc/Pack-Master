package com.packmaster.common.progress;

import java.util.function.LongSupplier;

/** Lets an action through at most once per interval. Used to throttle display refreshes. */
public final class IntervalGate {

    private final LongSupplier clock;
    private final long intervalMs;
    private long nextAllowedMs = Long.MIN_VALUE;

    public IntervalGate(LongSupplier clock, long intervalMs) {
        this.clock = clock;
        this.intervalMs = Math.max(0, intervalMs);
    }

    /** True, and the interval restarts, when at least one interval has passed since the last pass. */
    public synchronized boolean tryPass() {
        long now = clock.getAsLong();
        if (now < nextAllowedMs) return false;
        nextAllowedMs = now + intervalMs;
        return true;
    }
}
