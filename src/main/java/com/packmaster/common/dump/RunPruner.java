package com.packmaster.common.dump;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.packmaster.PackMaster;

import java.io.IOException;
import java.nio.file.DirectoryStream;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Deletes old dump runs so the output folder does not grow without bound.
 *
 * <p>Rules, applied to one pack's folder after a run finishes (or on demand):
 * <ul>
 *   <li>complete runs (a manifest.json that is not marked cancelled) are kept newest-first
 *       up to {@code keepRuns}; older ones are deleted;</li>
 *   <li>unfinished runs (no manifest.json, or marked cancelled) are deleted unless they are
 *       the run in progress;</li>
 *   <li>a run folder containing a {@code .keep} file is never deleted;</li>
 *   <li>{@code keepRuns <= 0} deletes nothing.</li>
 * </ul>
 */
public final class RunPruner {

    private RunPruner() {}

    public record RunEntry(Path dir, String runId, boolean complete, boolean cancelled, boolean kept) {}

    public record Result(List<Path> deleted, List<Path> kept, long bytesFreed, boolean dryRun) {
        public Result {
            deleted = List.copyOf(deleted);
            kept = List.copyOf(kept);
        }
    }

    /**
     * Prunes runs of {@code packId} under {@code outputRoot}.
     *
     * @param currentRun the run folder in progress or just finished; never deleted (may be null)
     * @param keepRuns   number of complete runs to keep; 0 or less disables pruning
     * @param dryRun     report what would be deleted without deleting
     */
    public static Result prune(Path outputRoot, String packId, int keepRuns, Path currentRun, boolean dryRun) {
        if (keepRuns <= 0) return new Result(List.of(), List.of(), 0, dryRun);
        Path packDir = outputRoot.resolve(packId);
        if (!Files.isDirectory(packDir)) return new Result(List.of(), List.of(), 0, dryRun);

        Path current = currentRun == null ? null : currentRun.toAbsolutePath().normalize();
        List<RunEntry> entries = new ArrayList<>();
        try (DirectoryStream<Path> stream = Files.newDirectoryStream(packDir)) {
            for (Path dir : stream) {
                if (!Files.isDirectory(dir)) continue;
                String runId = dir.getFileName().toString();
                boolean hasKeep = Files.exists(dir.resolve(".keep"));
                Path manifestPath = dir.resolve("manifest.json");
                boolean hasManifest = Files.exists(manifestPath);
                boolean cancelled = false;
                if (hasManifest) {
                    cancelled = isCancelled(manifestPath);
                }
                entries.add(new RunEntry(dir, runId, hasManifest && !cancelled, cancelled, hasKeep));
            }
        } catch (IOException e) {
            PackMaster.LOGGER.error("Failed to scan runs in {}", packDir, e);
            return new Result(List.of(), List.of(), 0, dryRun);
        }

        boolean anyComplete = entries.stream().anyMatch(RunEntry::complete);
        List<RunEntry> complete = entries.stream().filter(RunEntry::complete)
                .sorted(Comparator.comparing(RunEntry::runId).reversed()).toList();

        List<Path> toDelete = new ArrayList<>();
        List<Path> kept = new ArrayList<>();
        for (int index = 0; index < complete.size(); index++) {
            RunEntry e = complete.get(index);
            boolean overLimit = index >= keepRuns;
            boolean isCurrent = current != null && e.dir().toAbsolutePath().normalize().equals(current);
            if (!overLimit || isCurrent || e.kept()) {
                kept.add(e.dir());
            } else {
                toDelete.add(e.dir());
            }
        }
        // Incomplete runs are crashes or cancelled runs; after any complete run exists,
        // none of them can be the run in progress except the current one.
        for (RunEntry e : entries) {
            if (e.complete()) continue;
            boolean isCurrent = current != null && e.dir().toAbsolutePath().normalize().equals(current);
            if (isCurrent || e.kept() || !anyComplete) {
                kept.add(e.dir());
            } else {
                toDelete.add(e.dir());
            }
        }

        toDelete.sort(Comparator.comparing(p -> p.getFileName().toString()));
        List<Path> deleted = new ArrayList<>();
        long freed = 0;
        for (Path dir : toDelete) {
            long bytes = directorySize(dir);
            if (dryRun) {
                freed += bytes;
                deleted.add(dir);
                continue;
            }
            if (deleteRecursively(dir)) {
                freed += bytes;
                deleted.add(dir);
            }
        }
        return new Result(deleted, kept, freed, dryRun);
    }

    private static boolean isCancelled(Path manifestPath) {
        try {
            JsonObject manifest = JsonParser.parseString(Files.readString(manifestPath)).getAsJsonObject();
            return manifest.has("cancelled") && manifest.get("cancelled").getAsBoolean();
        } catch (Exception e) {
            // An unreadable manifest makes the run incomplete.
            return true;
        }
    }

    /** Total bytes of all regular files under {@code dir}. */
    public static long directorySize(Path dir) {
        if (!Files.isDirectory(dir)) return 0;
        long[] total = {0};
        try {
            Files.walkFileTree(dir, new SimpleFileVisitor<>() {
                @Override
                public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
                    if (attrs.isRegularFile()) total[0] += attrs.size();
                    return FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult visitFileFailed(Path file, IOException exc) {
                    return FileVisitResult.CONTINUE;
                }
            });
        } catch (IOException e) {
            PackMaster.LOGGER.warn("Failed to size {}: {}", dir, e.toString());
        }
        return total[0];
    }

    private static boolean deleteRecursively(Path dir) {
        try {
            Files.walkFileTree(dir, new SimpleFileVisitor<>() {
                @Override
                public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
                    Files.deleteIfExists(file);
                    return FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult postVisitDirectory(Path d, IOException exc) throws IOException {
                    Files.deleteIfExists(d);
                    return FileVisitResult.CONTINUE;
                }
            });
            return true;
        } catch (IOException e) {
            PackMaster.LOGGER.error("Failed to delete run folder {}", dir, e);
            return false;
        }
    }
}
