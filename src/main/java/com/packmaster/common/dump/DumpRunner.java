package com.packmaster.common.dump;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.packmaster.PackMaster;
import com.packmaster.common.audit.*;
import com.packmaster.common.config.PackMasterConfig;
import com.packmaster.common.io.AtomicFileWriter;
import com.packmaster.common.progress.ProgressContext;
import com.packmaster.common.progress.ProgressJob;
import com.packmaster.common.util.HashUtil;
import com.packmaster.common.util.PathSanitizer;
import com.packmaster.common.util.StableJson;
import com.packmaster.forge.command.AuditCommands;
import net.minecraft.server.MinecraftServer;
import net.neoforged.fml.ModList;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.*;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Orchestrates dataset dumpers, writes indexes, manifest, and checksums.
 */
public class DumpRunner {

    private static final DateTimeFormatter RUN_ID_FORMAT =
            DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss").withZone(ZoneOffset.UTC);

    public static DumpRunResult execute(DumpRequest request, MinecraftServer server, Path gameDir) {
        return execute(request, server, gameDir, ProgressJob.untracked(ProgressJob.Kind.DUMP));
    }

    /**
     * Runs a dump, reporting progress to {@code job} and stopping early when the
     * job is cancelled. A cancelled run keeps the files written so far and marks
     * itself {@code "cancelled": true} in manifest.json; checksums and the audit
     * report are skipped. The caller ends the job ({@link ProgressJob#complete()}
     * or {@link ProgressJob#fail}).
     */
    public static DumpRunResult execute(DumpRequest request, MinecraftServer server, Path gameDir,
                                        ProgressJob job) {
        long startTime = System.currentTimeMillis();
        String packId = PackIdGenerator.generate();
        String runId = RUN_ID_FORMAT.format(Instant.now());
        String runTimestamp = Instant.now().toString();

        Path outputRoot = request.getOutputRoot() != null
                ? request.getOutputRoot()
                : gameDir.resolve(PackMasterConfig.OUTPUT_ROOT.get());

        // Defence in depth: refuse runs that would write outside the server directory.
        try {
            PathSanitizer.assertWithinRoot(gameDir, outputRoot);
        } catch (IOException e) {
            PackMaster.LOGGER.error("Refusing dump: outputRoot escapes gameDir: {}", e.getMessage());
            return new DumpRunResult(outputRoot, packId, runId, List.of(), List.of(),
                    System.currentTimeMillis() - startTime, request.isDryRun());
        }

        // Refuse a dump that would likely fill the disk before creating anything.
        if (!request.isDryRun()) {
            DiskGuard.Requirement req = DiskGuard.check(outputRoot, packId,
                    PackMasterConfig.MIN_FREE_DISK_MB.get() * 1024L * 1024L);
            Optional<String> refusal = DiskGuard.refusal(req);
            if (refusal.isPresent()) {
                PackMaster.LOGGER.error("Refusing dump: {}", refusal.get());
                throw new IllegalStateException(refusal.get());
            }
        }

        Path runDir = outputRoot.resolve(packId).resolve(runId);
        Path datasetsDir = runDir.resolve("datasets");

        boolean pretty = PackMasterConfig.PRETTY_JSON.get();
        boolean dryRun = request.isDryRun();

        List<String> skippedDatasets = new ArrayList<>();
        List<String> notRunDatasets = Collections.synchronizedList(new ArrayList<>());

        PackMaster.LOGGER.info("Starting dump run: pack_id={}, run_id={}, dry_run={}", packId, runId, dryRun);
        PackMaster.LOGGER.info("Output directory: {}", runDir);

        // Determine which dumpers to run
        Collection<DatasetDumper> dumpers;
        if (request.isDumpAll()) {
            dumpers = DatasetRegistry.getAll();
        } else {
            List<DatasetDumper> resolved = new ArrayList<>();
            for (String datasetId : request.getDatasets()) {
                Optional<DatasetDumper> opt = DatasetRegistry.get(datasetId);
                if (opt.isPresent()) {
                    resolved.add(opt.get());
                } else {
                    PackMaster.LOGGER.warn("Requested dataset '{}' not found in registry, skipping", datasetId);
                    skippedDatasets.add(datasetId);
                }
            }
            dumpers = resolved;
        }

        // Separate world-context and static dumpers
        List<DatasetDumper> staticDumpers = dumpers.stream()
                .filter(d -> !d.requiresWorldContext())
                .collect(Collectors.toList());
        List<DatasetDumper> worldDumpers = dumpers.stream()
                .filter(DatasetDumper::requiresWorldContext)
                .collect(Collectors.toList());

        // Check world availability for world-context dumpers
        boolean worldAvailable = server != null && server.overworld() != null;
        if (!worldAvailable) {
            worldDumpers.forEach(d -> {
                PackMaster.LOGGER.warn("Skipping dataset '{}': requires world context but no world is loaded", d.getDatasetId());
                skippedDatasets.add(d.getDatasetId());
            });
            worldDumpers.clear();
        }

        List<DatasetDumper> allDumpers = new ArrayList<>(staticDumpers);
        allDumpers.addAll(worldDumpers);

        // Partition by thread-safety: main-thread-only dumpers (RecipeManager,
        // LootDataManager, ServerAdvancementManager, tag/registry iteration) must
        // not run concurrently with each other or with world ticks.
        List<DatasetDumper> mainThreadDumpers = allDumpers.stream()
                .filter(DatasetDumper::isMainThreadOnly)
                .collect(Collectors.toList());
        List<DatasetDumper> parallelDumpers = allDumpers.stream()
                .filter(d -> !d.isMainThreadOnly())
                .collect(Collectors.toList());

        // Plan progress: one step per dataset, one per main-thread dataset's file
        // writes (the slow part for recipes), then metadata, checksums and audit.
        List<Auditor> auditors = !dryRun && PackMasterConfig.INCLUDE_AUDIT_IN_DUMPS.get()
                ? AuditCommands.resolveAuditors(List.of())
                : List.of();
        boolean checksums = !dryRun && PackMasterConfig.INCLUDE_CHECKSUMS.get();
        job.plan(allDumpers.size());
        if (!dryRun) {
            job.plan(mainThreadDumpers.size());
            job.plan(1); // metadata
        }
        if (checksums) job.plan(1);
        job.plan(auditors.size());

        // Execute dumpers. Writes under the run folder take AtomicFileWriter's fast
        // path (no fsync per file unless durable_writes) and are hashed for
        // checksums.json as they are written.
        boolean durable = PackMasterConfig.DURABLE_WRITES.get();
        AtomicFileWriter.RunScope runScope = dryRun ? null : AtomicFileWriter.openRun(runDir, durable, checksums);
        int parallelism = PackMasterConfig.MAX_PARALLELISM.get();
        long datasetsStart = System.currentTimeMillis();
        List<DumpResult> parallelResults = new ArrayList<>();
        List<DumpResult> mainResults = new ArrayList<>();
        try {
            // Worker datasets run on a work-stealing pool. Registry datasets split
            // their entries across the same pool (see AbstractRegistryDumper), so a
            // 20k-entry dataset no longer runs on one thread while the others idle.
            // The largest datasets are submitted first.
            ForkJoinPool pool = parallelism > 1 && !parallelDumpers.isEmpty()
                    ? new ForkJoinPool(parallelism, DumpWorkerThread::new, null, false)
                    : null;
            try {
                Map<DatasetDumper, Future<DumpResult>> futures = new IdentityHashMap<>();
                if (pool != null) {
                    List<DatasetDumper> bySize = new ArrayList<>(parallelDumpers);
                    bySize.sort(Comparator.comparingInt(DumpRunner::estimatedSize).reversed());
                    for (DatasetDumper dumper : bySize) {
                        Path datasetDir = datasetsDir.resolve(dumper.getDatasetId());
                        futures.put(dumper, pool.submit(() ->
                                runDumper(dumper, datasetDir, request, server, pretty, dryRun, runTimestamp, job)));
                    }
                } else {
                    for (DatasetDumper dumper : parallelDumpers) {
                        Path datasetDir = datasetsDir.resolve(dumper.getDatasetId());
                        addResult(parallelResults, notRunDatasets, dumper.getDatasetId(),
                                runDumper(dumper, datasetDir, request, server, pretty, dryRun, runTimestamp, job));
                    }
                }

                // Main-thread datasets run while the pool works, rather than after it.
                // Only their data capture happens on the server thread: their file
                // writes are buffered and flushed from this thread afterwards, so the
                // server tick is never held up by disk I/O.
                for (DatasetDumper dumper : mainThreadDumpers) {
                    if (job.isCancelRequested()) {
                        notRunDatasets.add(dumper.getDatasetId());
                        continue;
                    }
                    Path datasetDir = datasetsDir.resolve(dumper.getDatasetId());
                    AtomicFileWriter.PendingWrites pending = new AtomicFileWriter.PendingWrites();
                    DumpResult captured = runOnServerThread(server, () ->
                            AtomicFileWriter.collectWrites(pending, () ->
                                    runDumper(dumper, datasetDir, request, server, pretty, dryRun, runTimestamp, job)),
                            datasetDir);
                    if (captured == null) {
                        notRunDatasets.add(dumper.getDatasetId());
                        continue;
                    }
                    if (captured.getDataset().equals(DISPATCH_FAILED) || dryRun) {
                        mainResults.add(captured);
                        continue;
                    }
                    ProgressJob.Step writing = job.begin(dumper.getDatasetId() + " (writing)");
                    try {
                        mainResults.add(flushPendingWrites(captured, pending, writing));
                    } finally {
                        writing.finish();
                    }
                }

                // Collect worker results in registry order, so output stays deterministic.
                // No time limit per dataset: a large pack legitimately takes longer than
                // any fixed limit, and /pm dump cancel stops a run that goes wrong.
                for (DatasetDumper dumper : parallelDumpers) {
                    Future<DumpResult> future = futures.get(dumper);
                    if (future == null) continue;
                    String datasetId = dumper.getDatasetId();
                    try {
                        addResult(parallelResults, notRunDatasets, datasetId, future.get());
                    } catch (Exception e) {
                        PackMaster.LOGGER.error("Dump task failed for dataset '{}'", datasetId, e);
                        parallelResults.add(new DumpResult(datasetId, 0, 0, 1, 0,
                                datasetsDir.resolve(datasetId),
                                List.of(new DumpResult.DumpError(datasetId,
                                        "Dump task failed: " + e.getMessage(),
                                        e.getClass().getSimpleName()))));
                    }
                }
            } finally {
                // Never shutdownNow(): interrupting a dumper mid-write closes its file
                // channel, and every write after that fails. Every task has finished
                // by now anyway, because each future was waited on above.
                if (pool != null) pool.shutdown();
            }
        } catch (RuntimeException e) {
            if (runScope != null) runScope.close();
            throw e;
        }
        long datasetsMs = System.currentTimeMillis() - datasetsStart;

        List<DumpResult> results = new ArrayList<>(parallelResults);
        results.addAll(mainResults);
        boolean cancelled = job.isCancelRequested();

        // Metadata, then checksums and the audit report, then manifest.json last:
        // the manifest marks a finished run, so a run cut short has none. A cancelled
        // run still gets one (marked cancelled), so its partial folder says what it holds.
        if (!dryRun) {
            try {
                ProgressJob.Step metadata = job.begin("metadata");
                try {
                    writeModlist(runDir, pretty);
                    writeTopLevelIndex(runDir, packId, runTimestamp, results, pretty);
                    writeReadme(runDir, packId, runId);
                } catch (IOException e) {
                    PackMaster.LOGGER.error("Failed to write metadata files", e);
                } finally {
                    metadata.finish();
                }

                if (checksums && !cancelled) {
                    ProgressJob.Step step = job.begin("checksums");
                    try {
                        // Hashed as each file was written; nothing is read back from disk.
                        writeChecksums(runDir, pretty, runScope.checksums());
                    } catch (IOException e) {
                        PackMaster.LOGGER.error("Failed to write checksums", e);
                    } finally {
                        step.finish();
                    }
                }

                // Optionally include audit report in dump output
                if (!auditors.isEmpty() && !job.isCancelRequested()) {
                    try {
                        String version = AuditCommands.getModVersion();
                        AuditEngine engine = new AuditEngine(version, auditors);
                        AuditResult auditResult = engine.runAll(gameDir, job);
                        if (!job.isCancelRequested()) {
                            AuditReport.writeIntoDumpRun(auditResult, runDir);
                            PackMaster.LOGGER.info("Audit report included in dump: {} errors, {} warnings",
                                auditResult.totalErrors(), auditResult.totalWarnings());
                        }
                    } catch (Exception e) {
                        PackMaster.LOGGER.error("Failed to include audit report in dump", e);
                    }
                }

                // A cancel that arrives during checksums or the audit leaves every dataset
                // written: the run is complete, only checksums.json or the audit report is missing.
                if (!cancelled && job.isCancelRequested()) {
                    PackMaster.LOGGER.warn("Dump cancelled after all datasets were written; checksums.json or the audit report may be missing");
                }

                try {
                    JsonObject timings = new JsonObject();
                    timings.addProperty("datasets_ms", datasetsMs);
                    timings.addProperty("total_ms", System.currentTimeMillis() - startTime);
                    timings.addProperty("parallelism", parallelism);
                    timings.addProperty("durable_writes", durable);
                    writeManifest(runDir, packId, runId, runTimestamp, results, request, pretty,
                            cancelled, notRunDatasets, timings, runScope.bytesWritten());
                } catch (IOException e) {
                    PackMaster.LOGGER.error("Failed to write manifest.json; this run will not be listed", e);
                }
            } finally {
                runScope.close();
            }
        }

        // Delete old runs now that this one is complete. A cancelled or dry run changes nothing.
        if (!dryRun && !cancelled) {
            try {
                RunPruner.Result pruned = RunPruner.prune(outputRoot, packId,
                        PackMasterConfig.KEEP_RUNS.get(), runDir, false);
                if (!pruned.deleted().isEmpty()) {
                    PackMaster.LOGGER.info("Pruned {} old run(s), freed {}: {}",
                            pruned.deleted().size(), DiskGuard.human(pruned.bytesFreed()), pruned.deleted());
                }
            } catch (RuntimeException e) {
                PackMaster.LOGGER.warn("Pruning old dump runs failed: {}", e.toString());
            }
        }

        long totalDuration = System.currentTimeMillis() - startTime;
        if (cancelled) {
            PackMaster.LOGGER.warn("Dump run cancelled after {}ms ({} datasets not run). Partial output: {}",
                    totalDuration, notRunDatasets.size(), runDir);
        } else {
            PackMaster.LOGGER.info("Dump run complete in {}ms (datasets {}ms, parallelism {}). Path: {}",
                    totalDuration, datasetsMs, parallelism, runDir);
        }

        return new DumpRunResult(runDir, packId, runId, results, skippedDatasets, totalDuration, dryRun,
                cancelled, List.copyOf(notRunDatasets));
    }

    /** Registry size for largest-first scheduling; unknown sizes go last. */
    private static int estimatedSize(DatasetDumper dumper) {
        try {
            return dumper.estimatedEntries();
        } catch (RuntimeException e) {
            return -1;
        }
    }

    /** Adds a dumper's result, or records it as not run when it never started (cancelled first). */
    private static void addResult(List<DumpResult> results, List<String> notRun, String datasetId,
                                  DumpResult result) {
        if (result == null) {
            notRun.add(datasetId);
        } else {
            results.add(result);
        }
    }

    /**
     * Runs a single dumper and logs timing. Exceptions are caught and folded
     * into a DumpError result so one failure does not abort the whole run.
     *
     * @return the result, or null when the job was cancelled before this dumper started
     */
    private static DumpResult runDumper(DatasetDumper dumper, Path datasetDir, DumpRequest request,
                                        MinecraftServer server, boolean pretty, boolean dryRun,
                                        String runTimestamp, ProgressJob job) {
        if (job.isCancelRequested()) {
            return null;
        }
        ProgressJob.Step step = job.begin(dumper.getDatasetId());
        PackMaster.LOGGER.info("Dumping dataset: {}", dumper.getDatasetId());
        long ds = System.currentTimeMillis();
        try {
            DumpResult result = ProgressContext.call(step, () ->
                    dumper.dump(datasetDir, request.getFilter(), server, pretty, dryRun, runTimestamp));
            PackMaster.LOGGER.info("Finished dataset '{}': {} entries, {} files, {} errors in {}ms",
                    dumper.getDatasetId(), result.getTotalEntries(),
                    result.getWrittenFiles(), result.getErrors(),
                    System.currentTimeMillis() - ds);
            for (DumpResult.DumpError error : result.getErrorList()) {
                PackMaster.LOGGER.error("Dataset '{}' error: {} ({})", dumper.getDatasetId(), error.getMessage(), error.getExceptionType());
            }
            return result;
        } catch (CancellationException e) {
            PackMaster.LOGGER.warn("Dataset '{}' cancelled after {}ms; its output is incomplete",
                    dumper.getDatasetId(), System.currentTimeMillis() - ds);
            return new DumpResult(dumper.getDatasetId(), step.done(), 0, 1,
                    System.currentTimeMillis() - ds, datasetDir,
                    List.of(new DumpResult.DumpError(dumper.getDatasetId(),
                            "Cancelled before the dataset finished; its output is incomplete",
                            "Cancelled")));
        } catch (Exception | StackOverflowError e) {
            // StackOverflowError is caught too: a runaway codec should fail its dataset,
            // not escape the server task and lose which dataset it was.
            PackMaster.LOGGER.error("Dump failed for dataset '{}'", dumper.getDatasetId(), e);
            return new DumpResult(dumper.getDatasetId(), 0, 0, 1,
                    System.currentTimeMillis() - ds, datasetDir,
                    List.of(new DumpResult.DumpError(dumper.getDatasetId(),
                            e.getMessage() != null ? e.getMessage() : "Dump failed",
                            e.getClass().getSimpleName())));
        } finally {
            step.finish();
        }
    }

    /**
     * Writes the files a main-thread dumper buffered, folding any failures into
     * its result as errors.
     */
    private static DumpResult flushPendingWrites(DumpResult result, AtomicFileWriter.PendingWrites pending,
                                                 ProgressJob.Step step) {
        if (pending.size() == 0) {
            return result;
        }
        long start = System.currentTimeMillis();
        int fileCount = pending.size();
        Map<Path, IOException> failures = pending.flush(step);
        long flushMs = System.currentTimeMillis() - start;
        // flush() advances the step once per file it attempts and stops early on cancel.
        int unwritten = fileCount - step.done();
        if (unwritten > 0) {
            PackMaster.LOGGER.warn("Dataset '{}': writing cancelled with {} of {} files not written",
                    result.getDataset(), unwritten, fileCount);
        } else {
            PackMaster.LOGGER.info("Wrote {} files for dataset '{}' in {}ms",
                    fileCount - failures.size(), result.getDataset(), flushMs);
        }
        if (failures.isEmpty() && unwritten == 0) {
            return new DumpResult(result.getDataset(), result.getTotalEntries(), result.getWrittenFiles(),
                    result.getErrors(), result.getDurationMs() + flushMs, result.getOutputPath(),
                    result.getErrorList());
        }

        List<DumpResult.DumpError> errors = new ArrayList<>(result.getErrorList());
        failures.forEach((path, e) -> {
            PackMaster.LOGGER.error("Dataset '{}' failed to write {}: {}", result.getDataset(), path, e.toString());
            errors.add(new DumpResult.DumpError(path.toString(),
                    "Write failed: " + e.getMessage(), e.getClass().getSimpleName()));
        });
        if (unwritten > 0) {
            errors.add(new DumpResult.DumpError(result.getDataset(),
                    "Cancelled with " + unwritten + " files not written; output is incomplete", "Cancelled"));
        }
        return new DumpResult(result.getDataset(), result.getTotalEntries(),
                Math.max(0, result.getWrittenFiles() - failures.size() - unwritten),
                result.getErrors() + failures.size() + (unwritten > 0 ? 1 : 0),
                result.getDurationMs() + flushMs, result.getOutputPath(), errors);
    }

    /** Dataset id of the result {@link #runOnServerThread} returns when dispatch fails. */
    private static final String DISPATCH_FAILED = "unknown";

    /**
     * Run the given work on the server main thread and wait for completion.
     * If the server is null or we are already on the server thread, run inline.
     */
    private static DumpResult runOnServerThread(MinecraftServer server,
                                                java.util.function.Supplier<DumpResult> work,
                                                Path datasetDir) {
        if (server == null || server.isSameThread()) {
            return work.get();
        }
        try {
            // Wait without a fixed limit, but give up when the run is cancelled or the
            // server stops: a stopping server never runs queued tasks.
            CompletableFuture<DumpResult> future = server.submit(work::get);
            while (true) {
                try {
                    return future.get(1, TimeUnit.SECONDS);
                } catch (TimeoutException waiting) {
                    if (!server.isRunning()) {
                        throw new IllegalStateException("server stopped before the dataset ran");
                    }
                }
            }
        } catch (Exception e) {
            PackMaster.LOGGER.error("Main-thread dump task failed", e);
            return new DumpResult(DISPATCH_FAILED, 0, 0, 1, 0, datasetDir,
                    List.of(new DumpResult.DumpError(DISPATCH_FAILED,
                            "Main-thread dispatch failed: " + e.getMessage(),
                            e.getClass().getSimpleName())));
        }
    }

    private static void writeManifest(Path runDir, String packId, String runId,
                                       String timestamp, List<DumpResult> results,
                                       DumpRequest request, boolean pretty,
                                       boolean cancelled, List<String> notRunDatasets,
                                       JsonObject timings, long totalBytes) throws IOException {
        JsonObject manifest = new JsonObject();
        manifest.addProperty("pack_id", packId);
        manifest.addProperty("run_id", runId);
        manifest.addProperty("mc_version", PackIdGenerator.getMinecraftVersion());
        manifest.addProperty("neoforge_version", PackIdGenerator.getNeoForgeVersion());
        manifest.addProperty("packmaster_version", PackIdGenerator.getPackMasterVersion());
        manifest.addProperty("timestamp", timestamp);
        manifest.addProperty("dry_run", request.isDryRun());
        manifest.addProperty("dump_all", request.isDumpAll());
        // Only present on cancelled runs, so complete runs keep their usual manifest.
        if (cancelled) {
            manifest.addProperty("cancelled", true);
            JsonArray notRun = new JsonArray();
            notRunDatasets.stream().sorted().forEach(notRun::add);
            manifest.add("datasets_not_run", notRun);
        }

        JsonObject options = new JsonObject();
        options.addProperty("pretty_json", PackMasterConfig.PRETTY_JSON.get());
        options.addProperty("include_indexes", PackMasterConfig.INCLUDE_INDEXES.get());
        options.addProperty("include_checksums", PackMasterConfig.INCLUDE_CHECKSUMS.get());
        manifest.add("options", options);

        if (!request.getFilter().isEmpty()) {
            manifest.addProperty("filter", request.getFilter().toString());
        }

        JsonArray datasetsArr = new JsonArray();
        for (DumpResult r : results) {
            JsonObject ds = new JsonObject();
            ds.addProperty("dataset", r.getDataset());
            ds.addProperty("total_entries", r.getTotalEntries());
            ds.addProperty("written_files", r.getWrittenFiles());
            ds.addProperty("errors", r.getErrors());
            ds.addProperty("duration_ms", r.getDurationMs());
            datasetsArr.add(ds);
        }
        manifest.add("datasets", datasetsArr);

        manifest.addProperty("mod_count", PackIdGenerator.getModList().size());
        manifest.addProperty("total_bytes", totalBytes);
        manifest.add("timings", timings);

        // Forced to disk even when the rest of the run is not: it marks a finished run.
        AtomicFileWriter.writeDurable(runDir.resolve("manifest.json"),
                StableJson.toStableJson(manifest, pretty));
    }

    private static void writeModlist(Path runDir, boolean pretty) throws IOException {
        JsonObject root = new JsonObject();
        root.addProperty("mc_version", PackIdGenerator.getMinecraftVersion());
        root.addProperty("neoforge_version", PackIdGenerator.getNeoForgeVersion());
        root.add("mods", PackIdGenerator.getModListJson());
        root.addProperty("total_mods", PackIdGenerator.getModList().size());

        AtomicFileWriter.write(runDir.resolve("modlist.json"),
                StableJson.toStableJson(root, pretty));
    }

    private static void writeTopLevelIndex(Path runDir, String packId, String timestamp,
                                            List<DumpResult> results, boolean pretty) throws IOException {
        JsonObject index = new JsonObject();
        index.addProperty("pack_id", packId);
        index.addProperty("timestamp", timestamp);

        int totalEntries = 0;
        int totalFiles = 0;
        int totalErrors = 0;

        JsonArray datasets = new JsonArray();
        for (DumpResult r : results) {
            JsonObject ds = new JsonObject();
            ds.addProperty("id", r.getDataset());
            ds.addProperty("path", "datasets/" + r.getDataset());
            ds.addProperty("entries", r.getTotalEntries());
            ds.addProperty("files", r.getWrittenFiles());
            ds.addProperty("errors", r.getErrors());
            datasets.add(ds);

            totalEntries += r.getTotalEntries();
            totalFiles += r.getWrittenFiles();
            totalErrors += r.getErrors();
        }
        index.add("datasets", datasets);

        JsonObject summary = new JsonObject();
        summary.addProperty("total_datasets", results.size());
        summary.addProperty("total_entries", totalEntries);
        summary.addProperty("total_files", totalFiles);
        summary.addProperty("total_errors", totalErrors);
        index.add("summary", summary);

        AtomicFileWriter.write(runDir.resolve("index.json"),
                StableJson.toStableJson(index, pretty));
    }

    private static void writeChecksums(Path runDir, boolean pretty, Map<String, String> hashes) throws IOException {
        JsonObject checksums = new JsonObject();
        hashes.forEach(checksums::addProperty);
        AtomicFileWriter.write(runDir.resolve("checksums.json"),
                StableJson.toStableJson(checksums, pretty));
    }

    private static void writeReadme(Path runDir, String packId, String runId) throws IOException {
        String readme = """
                Pack Master Data Dump
                =====================

                Pack ID:  %s
                Run ID:   %s

                This directory contains exported Minecraft game data organized for
                easy querying by tools and LLMs.

                Structure:
                  manifest.json   - Pack info, versions, dump options, timings; written
                                    last, so a run without one did not finish
                  index.json      - Top-level summary and pointers to all datasets
                  checksums.json  - SHA-256 hashes of all files for quick diffing
                  modlist.json    - Complete list of installed mods with versions
                  datasets/       - All exported data, organized by dataset type

                Each dataset folder contains:
                  index.json      - Entry count, per-entry id, category and by_mod_path,
                                    plus category_summary and namespace_summary
                  by_mod/         - Entries organized by source mod namespace
                  errors.json     - Any entries that failed to export (if any)

                File Naming:
                  Resource locations (e.g., minecraft:diamond_sword) become paths:
                    namespace/path.json (e.g., minecraft/diamond_sword.json)

                Generated by Pack Master mod.
                """.formatted(packId, runId);

        AtomicFileWriter.write(runDir.resolve("README.txt"), readme);
    }

    /**
     * Overall result of a dump run.
     */
    public static class DumpRunResult {
        private final Path outputPath;
        private final String packId;
        private final String runId;
        private final List<DumpResult> results;
        private final List<String> skippedDatasets;
        private final long totalDurationMs;
        private final boolean dryRun;
        private final boolean cancelled;
        private final List<String> notRunDatasets;

        public DumpRunResult(Path outputPath, String packId, String runId,
                             List<DumpResult> results, List<String> skippedDatasets,
                             long totalDurationMs, boolean dryRun) {
            this(outputPath, packId, runId, results, skippedDatasets, totalDurationMs, dryRun, false, List.of());
        }

        public DumpRunResult(Path outputPath, String packId, String runId,
                             List<DumpResult> results, List<String> skippedDatasets,
                             long totalDurationMs, boolean dryRun,
                             boolean cancelled, List<String> notRunDatasets) {
            this.cancelled = cancelled;
            this.notRunDatasets = notRunDatasets;
            this.outputPath = outputPath;
            this.packId = packId;
            this.runId = runId;
            this.results = results;
            this.skippedDatasets = skippedDatasets;
            this.totalDurationMs = totalDurationMs;
            this.dryRun = dryRun;
        }

        public Path getOutputPath() { return outputPath; }
        public String getPackId() { return packId; }
        public String getRunId() { return runId; }
        public List<DumpResult> getResults() { return results; }
        public List<String> getSkippedDatasets() { return skippedDatasets; }
        public long getTotalDurationMs() { return totalDurationMs; }
        public boolean isDryRun() { return dryRun; }
        /** True when the run was cancelled; its output folder is incomplete. */
        public boolean isCancelled() { return cancelled; }
        /** Datasets that never started because the run was cancelled first. */
        public List<String> getNotRunDatasets() { return notRunDatasets; }

        public int getTotalEntries() { return results.stream().mapToInt(DumpResult::getTotalEntries).sum(); }
        public int getTotalFiles() { return results.stream().mapToInt(DumpResult::getWrittenFiles).sum(); }
        public int getTotalErrors() { return results.stream().mapToInt(DumpResult::getErrors).sum(); }
    }
}
