package com.packmaster.common.progress;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongSupplier;

/**
 * Tracks running and recently finished jobs. At most one job of each kind runs
 * at a time: a second dump is refused while one is running, so two runs never
 * write into the output tree at once.
 */
public final class ProgressRegistry {

    /** The registry the commands, events and MCP tools share. */
    public static final ProgressRegistry GLOBAL = new ProgressRegistry(System::currentTimeMillis);

    private final LongSupplier clock;
    private final AtomicLong nextId = new AtomicLong(1);
    private final Map<ProgressJob.Kind, ProgressJob> active = new EnumMap<>(ProgressJob.Kind.class);
    private final Map<ProgressJob.Kind, ProgressJob> lastFinished = new EnumMap<>(ProgressJob.Kind.class);

    public ProgressRegistry(LongSupplier clock) {
        this.clock = clock;
    }

    /**
     * Starts a job of {@code kind}, or returns empty when one of that kind is
     * already running.
     */
    public synchronized Optional<ProgressJob> tryStart(ProgressJob.Kind kind, String title, String startedBy) {
        ProgressJob running = active.get(kind);
        if (running != null && running.isRunning()) return Optional.empty();
        String id = kind.name().toLowerCase() + "-" + nextId.getAndIncrement();
        ProgressJob job = new ProgressJob(id, kind, title, startedBy, clock);
        job.onFinish(this::finished);
        active.put(kind, job);
        return Optional.of(job);
    }

    private synchronized void finished(ProgressJob job) {
        if (active.get(job.kind()) == job) active.remove(job.kind());
        lastFinished.put(job.kind(), job);
    }

    public synchronized Optional<ProgressJob> active(ProgressJob.Kind kind) {
        return Optional.ofNullable(active.get(kind));
    }

    public synchronized List<ProgressJob> active() {
        return new ArrayList<>(active.values());
    }

    public synchronized Optional<ProgressJob> lastFinished(ProgressJob.Kind kind) {
        return Optional.ofNullable(lastFinished.get(kind));
    }

    public synchronized List<ProgressJob> lastFinished() {
        return new ArrayList<>(lastFinished.values());
    }

    /** Asks every running job to stop, e.g. when the server shuts down. */
    public void cancelAll(String by) {
        for (ProgressJob job : active()) job.requestCancel(by);
    }
}
