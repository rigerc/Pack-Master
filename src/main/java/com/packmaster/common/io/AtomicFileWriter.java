package com.packmaster.common.io;

import com.packmaster.PackMaster;
import com.packmaster.common.progress.ProgressJob;
import com.packmaster.common.util.HashUtil;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Supplier;

/**
 * Writes files atomically: write to temp file, force it to disk, then move/replace.
 * <p>
 * Inside an open dump run ({@link #openRun}) writes are fast instead: no
 * temp file and no force to disk, which costs about 15 ms a file on some disks
 * and dominated dump time. A run writes into a fresh folder and writes
 * {@code manifest.json} last with {@link #writeDurable}, so a run cut short by
 * a crash has no manifest and run discovery skips it.
 */
public final class AtomicFileWriter {

    /** Open dump runs; writes under their folder take the fast path and are hashed. */
    private static final CopyOnWriteArrayList<RunScope> RUNS = new CopyOnWriteArrayList<>();

    /**
     * When set on the current thread, writes are buffered into this sink instead of
     * hitting the disk. Used to keep file I/O (and its fsyncs) off the server thread.
     */
    private static final ThreadLocal<PendingWrites> DEFERRED = new ThreadLocal<>();

    private AtomicFileWriter() {}

    /**
     * Run {@code work} with every write on this thread buffered into {@code sink}
     * rather than written to disk. Call {@link PendingWrites#flush()} afterwards,
     * from any thread, to persist them.
     */
    public static <T> T collectWrites(PendingWrites sink, Supplier<T> work) {
        PendingWrites previous = DEFERRED.get();
        DEFERRED.set(sink);
        try {
            return work.get();
        } finally {
            if (previous == null) {
                DEFERRED.remove();
            } else {
                DEFERRED.set(previous);
            }
        }
    }

    /**
     * Starts a dump run rooted at {@code root}. Until the scope is closed, every
     * write under {@code root} from any thread skips the temp file and the force
     * to disk (unless {@code durable}), and records the file's SHA-256 when
     * {@code collectChecksums} is set.
     */
    public static RunScope openRun(Path root, boolean durable, boolean collectChecksums) {
        RunScope scope = new RunScope(root.toAbsolutePath().normalize(), durable, collectChecksums);
        RUNS.add(scope);
        return scope;
    }

    /**
     * Write content to a file atomically.
     * Creates parent directories if needed.
     */
    public static void write(Path target, String content) throws IOException {
        writeBytes(target, content.getBytes(StandardCharsets.UTF_8));
    }

    /**
     * Writes atomically with a force to disk even inside a dump run. Used for the
     * file that marks a run complete ({@code manifest.json}). Never buffered.
     */
    public static void writeDurable(Path target, String content) throws IOException {
        byte[] bytes = content.getBytes(StandardCharsets.UTF_8);
        writeAtomic(target, bytes);
        RunScope scope = scopeFor(target);
        if (scope != null) scope.record(target, bytes);
    }

    /**
     * Write bytes to a file atomically with a durability barrier: the temp file
     * is force-synced to disk before the atomic rename. Without the force() call
     * a power failure between write and rename can leave either nothing or a
     * zero-length file where data was expected.
     */
    public static void writeBytes(Path target, byte[] content) throws IOException {
        PendingWrites deferred = DEFERRED.get();
        if (deferred != null) {
            deferred.add(target, content.clone());
            return;
        }
        writeNow(target, content);
    }

    private static void writeNow(Path target, byte[] content) throws IOException {
        RunScope scope = scopeFor(target);
        if (scope != null && !scope.durable) {
            writeFast(target, content);
        } else {
            writeAtomic(target, content);
        }
        if (scope != null) scope.record(target, content);
    }

    private static RunScope scopeFor(Path target) {
        if (RUNS.isEmpty()) return null;
        Path normalized = target.toAbsolutePath().normalize();
        for (RunScope scope : RUNS) {
            if (normalized.startsWith(scope.root)) return scope;
        }
        return null;
    }

    /** A plain write: no temp file, no force to disk. */
    private static void writeFast(Path target, byte[] content) throws IOException {
        try {
            Files.createDirectories(target.getParent());
            Files.write(target, content, StandardOpenOption.CREATE,
                    StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE);
        } catch (IOException e) {
            PackMaster.LOGGER.warn("Write failed for {}: {}", target, e.toString());
            throw e;
        }
    }

    private static void writeAtomic(Path target, byte[] content) throws IOException {
        Files.createDirectories(target.getParent());
        Path temp = target.resolveSibling(target.getFileName() + ".tmp");
        try {
            try (FileChannel ch = FileChannel.open(temp,
                    StandardOpenOption.CREATE,
                    StandardOpenOption.TRUNCATE_EXISTING,
                    StandardOpenOption.WRITE)) {
                int written = 0;
                while (written < content.length) {
                    written += ch.write(java.nio.ByteBuffer.wrap(content, written, content.length - written));
                }
                // Flush data (but not metadata — cheaper on ext4/xfs, still enough to
                // guarantee a byte-identical file on rename). Use force(true) if strict
                // metadata durability becomes important.
                ch.force(false);
            }
            try {
                Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException e) {
                // Fallback for filesystems (e.g. some Windows network shares) that
                // don't support atomic move. Best-effort: REPLACE_EXISTING only.
                Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException e) {
            try {
                Files.deleteIfExists(temp);
            } catch (IOException ignored) {}
            PackMaster.LOGGER.warn("Atomic write failed for {}: {}", target, e.toString());
            throw e;
        }
    }

    /** An open dump run: see {@link #openRun}. Close it when the run ends. */
    public static final class RunScope implements AutoCloseable {
        private final Path root;
        private final boolean durable;
        private final Map<String, String> checksums;
        private final java.util.concurrent.atomic.AtomicLong bytes = new java.util.concurrent.atomic.AtomicLong();

        private RunScope(Path root, boolean durable, boolean collectChecksums) {
            this.root = root;
            this.durable = durable;
            this.checksums = collectChecksums ? new ConcurrentHashMap<>() : null;
        }

        private void record(Path target, byte[] content) {
            bytes.addAndGet(content.length);
            if (checksums == null) return;
            String rel = root.relativize(target.toAbsolutePath().normalize()).toString().replace('\\', '/');
            if (rel.equals("checksums.json")) return;
            checksums.put(rel, HashUtil.sha256(content));
        }

        /** Total bytes written through this run so far. */
        public long bytesWritten() {
            return bytes.get();
        }

        /**
         * SHA-256 of every file written in this run so far, by path relative to the
         * run folder, sorted. Empty when checksums are not collected.
         */
        public Map<String, String> checksums() {
            return checksums == null ? Map.of() : new TreeMap<>(checksums);
        }

        @Override
        public void close() {
            RUNS.remove(this);
        }
    }

    /**
     * Writes buffered by {@link #collectWrites}. Not thread-safe: fill it on one
     * thread, then flush it after that work has completed (e.g. after Future.get()).
     */
    public static final class PendingWrites {
        private final Map<Path, byte[]> files = new LinkedHashMap<>();

        void add(Path target, byte[] content) {
            // A later write to the same path replaces the earlier one, as on disk.
            files.remove(target);
            files.put(target, content);
        }

        public int size() {
            return files.size();
        }

        /**
         * Write every buffered file to disk in the order it was written.
         *
         * @return the files that failed, mapped to their error; empty when all succeeded
         */
        public Map<Path, IOException> flush() {
            return flush(null);
        }

        /**
         * Like {@link #flush()}, reporting each file to {@code step}. When the step's
         * job is cancelled, stops and drops the files not yet written.
         */
        public Map<Path, IOException> flush(ProgressJob.Step step) {
            if (step != null) step.setTotal(files.size());
            Map<Path, IOException> failures = new LinkedHashMap<>();
            for (Map.Entry<Path, byte[]> e : files.entrySet()) {
                if (step != null) {
                    if (step.isCancelRequested()) break;
                    step.advance();
                }
                try {
                    writeNow(e.getKey(), e.getValue());
                } catch (IOException ex) {
                    failures.put(e.getKey(), ex);
                }
            }
            files.clear();
            return failures.isEmpty() ? Collections.emptyMap() : failures;
        }
    }
}
