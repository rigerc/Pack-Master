package com.packmaster.common.progress;

import java.util.function.Supplier;

/**
 * The progress step the current thread is working on. {@code DumpRunner} sets it
 * around each dataset so dumpers can report per-entry progress and stop on
 * cancel without a progress parameter in {@code DatasetDumper.dump}.
 */
public final class ProgressContext {

    private static final ThreadLocal<ProgressJob.Step> CURRENT = new ThreadLocal<>();

    private ProgressContext() {}

    /** Runs {@code work} with {@code step} as this thread's current step. */
    public static <T> T call(ProgressJob.Step step, Supplier<T> work) {
        ProgressJob.Step previous = CURRENT.get();
        CURRENT.set(step);
        try {
            return work.get();
        } finally {
            if (previous == null) {
                CURRENT.remove();
            } else {
                CURRENT.set(previous);
            }
        }
    }

    /** This thread's current step, or null when nothing is reporting progress. */
    public static ProgressJob.Step current() {
        return CURRENT.get();
    }
}
