package com.packmaster.common.io;

import com.packmaster.PackMaster;
import com.packmaster.common.progress.ProgressJob;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Supplier;

/**
 * Writes files atomically: write to temp file, then move/replace.
 */
public final class AtomicFileWriter {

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
     * Write content to a file atomically.
     * Creates parent directories if needed.
     */
    public static void write(Path target, String content) throws IOException {
        writeBytes(target, content.getBytes(StandardCharsets.UTF_8));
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
