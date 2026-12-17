package com.packmaster.common.progress;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.function.LongSupplier;

/**
 * Progress of one long-running Pack Master job (a dump or an audit).
 * <p>
 * Work is split into weighted steps: the job is told up front how many steps it
 * will run ({@link #plan}), and each step reports its own sub-progress
 * ({@link Step#setTotal}, {@link Step#advance}). Steps may run concurrently on
 * several threads; every method here is thread-safe. Displays read the job by
 * polling, so reporting never blocks the worker threads.
 */
public final class ProgressJob {

    public enum Kind {
        DUMP("Dump"),
        AUDIT("Audit");

        private final String label;

        Kind(String label) { this.label = label; }

        public String label() { return label; }
    }

    public enum State { RUNNING, COMPLETED, FAILED, CANCELLED }

    private final String id;
    private final Kind kind;
    private final String title;
    private final String startedBy;
    private final LongSupplier clock;
    private final long startedAtMs;

    private final AtomicInteger plannedSteps = new AtomicInteger();
    private final AtomicInteger completedSteps = new AtomicInteger();
    private final List<Step> activeSteps = new CopyOnWriteArrayList<>();
    private final AtomicBoolean cancelRequested = new AtomicBoolean();
    private final AtomicReference<State> state = new AtomicReference<>(State.RUNNING);
    private volatile String cancelledBy;
    private volatile String failureReason;
    private volatile long endedAtMs = -1;
    private volatile Consumer<ProgressJob> onFinish;

    public ProgressJob(String id, Kind kind, String title, String startedBy, LongSupplier clock) {
        this.id = id;
        this.kind = kind;
        this.title = title;
        this.startedBy = startedBy;
        this.clock = clock;
        this.startedAtMs = clock.getAsLong();
    }

    /** A job that no registry tracks and no display shows, for callers that don't report progress. */
    public static ProgressJob untracked(Kind kind) {
        return new ProgressJob("untracked", kind, kind.label(), "internal", System::currentTimeMillis);
    }

    void onFinish(Consumer<ProgressJob> callback) { this.onFinish = callback; }

    // ---- planning and reporting ----

    /** Adds {@code steps} to the number of steps this job expects to run. */
    public void plan(int steps) {
        if (steps > 0) plannedSteps.addAndGet(steps);
    }

    /** Starts a step. Call {@link Step#finish()} when it ends, normally from a finally block. */
    public Step begin(String label) {
        Step step = new Step(label);
        activeSteps.add(step);
        return step;
    }

    // ---- cancellation ----

    /**
     * Asks the job to stop at its next check. Returns false when the job has
     * already finished or a cancel was already requested.
     */
    public boolean requestCancel(String by) {
        if (state.get() != State.RUNNING) return false;
        if (!cancelRequested.compareAndSet(false, true)) return false;
        this.cancelledBy = by;
        return true;
    }

    public boolean isCancelRequested() { return cancelRequested.get(); }

    /** Throws {@link CancellationException} when a cancel was requested. */
    public void checkCancelled() {
        if (cancelRequested.get()) throw new CancellationException(kind.label() + " cancelled");
    }

    // ---- completion ----

    /** Ends the job: {@link State#CANCELLED} if a cancel was requested, otherwise {@link State#COMPLETED}. */
    public void complete() {
        finish(cancelRequested.get() ? State.CANCELLED : State.COMPLETED, null);
    }

    public void fail(String reason) {
        finish(State.FAILED, reason);
    }

    private void finish(State end, String reason) {
        if (!state.compareAndSet(State.RUNNING, end)) return;
        this.failureReason = reason;
        this.endedAtMs = clock.getAsLong();
        activeSteps.clear();
        Consumer<ProgressJob> callback = onFinish;
        if (callback != null) callback.accept(this);
    }

    // ---- reading ----

    public String id() { return id; }
    public Kind kind() { return kind; }
    public String title() { return title; }
    public String startedBy() { return startedBy; }
    public State state() { return state.get(); }
    public boolean isRunning() { return state.get() == State.RUNNING; }
    public String cancelledBy() { return cancelledBy; }
    public String failureReason() { return failureReason; }
    public int plannedSteps() { return plannedSteps.get(); }
    public int completedSteps() { return completedSteps.get(); }
    public long startedAtMs() { return startedAtMs; }
    /** When the job ended, or -1 while it runs. */
    public long endedAtMs() { return endedAtMs; }
    /** Milliseconds since the job ended, or -1 while it runs. */
    public long sinceEndMs() {
        long end = endedAtMs;
        return end < 0 ? -1 : clock.getAsLong() - end;
    }

    public long elapsedMs() {
        long end = endedAtMs;
        return (end >= 0 ? end : clock.getAsLong()) - startedAtMs;
    }

    /** Overall progress in [0, 1]. Only a completed job reports exactly 1. */
    public double fraction() {
        if (state.get() == State.COMPLETED) return 1.0;
        double done = completedSteps.get();
        int active = 0;
        for (Step step : activeSteps) {
            done += step.fraction();
            active++;
        }
        int total = Math.max(plannedSteps.get(), completedSteps.get() + active);
        if (total == 0) return 0.0;
        return Math.min(0.999, Math.max(0.0, done / total));
    }

    /** Estimated time left, once enough of the job has run to make a guess. */
    public Optional<Long> etaMs() {
        if (state.get() != State.RUNNING) return Optional.empty();
        double f = fraction();
        long elapsed = elapsedMs();
        if (f < 0.02 || elapsed < 1000) return Optional.empty();
        return Optional.of((long) (elapsed * (1 - f) / f));
    }

    /**
     * What the job is doing now, e.g. {@code "recipes 3120/8044 (+2 more)"}: the
     * most recently started step that is still running, and how many others run
     * alongside it.
     */
    public String currentActivity() {
        Step latest = null;
        int count = 0;
        for (Step step : activeSteps) {
            latest = step;
            count++;
        }
        if (latest == null) {
            return switch (state.get()) {
                case RUNNING -> "starting";
                case COMPLETED -> "done";
                case FAILED -> "failed";
                case CANCELLED -> "cancelled";
            };
        }
        String text = latest.describe();
        return count > 1 ? text + " (+" + (count - 1) + " more)" : text;
    }

    /** A plain snapshot for JSON output (MCP status). */
    public Map<String, Object> toMap() {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("id", id);
        map.put("kind", kind.name().toLowerCase());
        map.put("title", title);
        map.put("state", state.get().name().toLowerCase());
        map.put("started_by", startedBy);
        map.put("percent", (int) Math.floor(fraction() * 100));
        map.put("completed_steps", completedSteps.get());
        map.put("planned_steps", plannedSteps.get());
        map.put("activity", currentActivity());
        map.put("elapsed_ms", elapsedMs());
        etaMs().ifPresent(eta -> map.put("eta_ms", eta));
        if (cancelledBy != null) map.put("cancelled_by", cancelledBy);
        if (failureReason != null) map.put("failure", failureReason);
        return map;
    }

    /** One unit of planned work. Sub-progress is optional; a step without it counts 0 until it finishes. */
    public final class Step {
        private final String label;
        private final AtomicInteger done = new AtomicInteger();
        private final AtomicInteger total = new AtomicInteger();
        private final AtomicBoolean finished = new AtomicBoolean();

        private Step(String label) { this.label = label; }

        public String label() { return label; }

        public void setTotal(int units) { total.set(Math.max(0, units)); }

        public void advance() { done.incrementAndGet(); }

        public void advance(int units) { if (units > 0) done.addAndGet(units); }

        public int done() { return done.get(); }

        public int total() { return total.get(); }

        /** The job this step belongs to. */
        public ProgressJob job() { return ProgressJob.this; }

        /** Throws {@link CancellationException} when the job was asked to cancel. */
        public void checkCancelled() { ProgressJob.this.checkCancelled(); }

        public boolean isCancelRequested() { return ProgressJob.this.isCancelRequested(); }

        double fraction() {
            int t = total.get();
            if (t <= 0) return 0.0;
            return Math.min(1.0, (double) done.get() / t);
        }

        String describe() {
            int t = total.get();
            return t > 0 ? label + " " + Math.min(done.get(), t) + "/" + t : label;
        }

        /** Marks the step done. Safe to call more than once. */
        public void finish() {
            if (!finished.compareAndSet(false, true)) return;
            if (activeSteps.remove(this)) completedSteps.incrementAndGet();
        }
    }
}
