package com.packmaster.common.dump;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.packmaster.PackMaster;
import com.packmaster.common.diff.RunDiscovery;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * Refuses a dump that would likely fill the disk.
 *
 * <p>The estimate is the larger of a fixed floor and twice the newest complete run's
 * size: the previous run (which may be replaced later) plus room for this one.
 */
public final class DiskGuard {

    private DiskGuard() {}

    public record Requirement(long freeBytes, long requiredBytes, long lastRunBytes, boolean lastRunKnown) {
        public boolean ok() { return freeBytes >= requiredBytes; }
    }

    /**
     * Computes the free-space requirement for a dump of {@code packId}.
     * {@code minFreeBytes} is the fixed floor (0 allowed).
     */
    public static Requirement check(Path outputRoot, String packId, long minFreeBytes) {
        long lastRun = lastRunBytes(outputRoot, packId);
        long required = Math.max(Math.max(0, minFreeBytes), 2 * lastRun);
        return new Requirement(freeBytes(outputRoot), required, lastRun, lastRun > 0);
    }

    /** Human-readable refusal message, or empty when there is enough room. */
    public static Optional<String> refusal(Requirement r) {
        if (r.ok()) return Optional.empty();
        String reason = String.format(Locale.ROOT,
                "Not enough free disk space: %s free, but this dump needs at least %s "
                        + "(larger of the configured minimum and 2x the last run's %s). "
                        + "Free space first, or lower keep_runs / min_free_disk_mb in the config.",
                human(r.freeBytes()), human(r.requiredBytes()), human(r.lastRunBytes()));
        return Optional.of(reason);
    }

    /** Bytes the newest complete run of {@code packId} occupies, or 0 when there is none. */
    public static long lastRunBytes(Path outputRoot, String packId) {
        List<RunDiscovery.RunInfo> runs = RunDiscovery.findRuns(outputRoot, packId);
        if (runs.isEmpty()) return 0;
        Path newest = runs.get(runs.size() - 1).path();
        long fromManifest = manifestTotalBytes(newest);
        return fromManifest > 0 ? fromManifest : RunPruner.directorySize(newest);
    }

    private static long manifestTotalBytes(Path runDir) {
        Path manifestPath = runDir.resolve("manifest.json");
        if (!Files.exists(manifestPath)) return 0;
        try {
            JsonObject manifest = JsonParser.parseString(Files.readString(manifestPath)).getAsJsonObject();
            if (manifest.has("total_bytes") && manifest.get("total_bytes").isJsonPrimitive()) {
                return manifest.get("total_bytes").getAsLong();
            }
        } catch (Exception e) {
            PackMaster.LOGGER.debug("Could not read total_bytes from {}", manifestPath, e);
        }
        return 0;
    }

    /** Usable space on the filesystem that will hold {@code outputRoot} (which may not exist yet). */
    public static long freeBytes(Path outputRoot) {
        try {
            Path probe = outputRoot.toAbsolutePath();
            while (probe != null && !Files.exists(probe)) probe = probe.getParent();
            if (probe == null) return Long.MAX_VALUE;
            return Files.getFileStore(probe).getUsableSpace();
        } catch (IOException e) {
            PackMaster.LOGGER.warn("Could not read free disk space for {}: {}", outputRoot, e.toString());
            return Long.MAX_VALUE;
        }
    }

    public static String human(long bytes) {
        if (bytes >= 1L << 30) return String.format(Locale.ROOT, "%.2f GB", bytes / (double) (1L << 30));
        if (bytes >= 1L << 20) return String.format(Locale.ROOT, "%.1f MB", bytes / (double) (1L << 20));
        if (bytes >= 1L << 10) return String.format(Locale.ROOT, "%.1f KB", bytes / (double) (1L << 10));
        return bytes + " B";
    }
}
