package com.packmaster.forge.dumper;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.packmaster.PackMaster;
import com.packmaster.common.categorize.Categorizer;
import com.packmaster.common.dump.*;
import com.packmaster.common.io.AtomicFileWriter;
import com.packmaster.common.progress.ProgressContext;
import com.packmaster.common.progress.ProgressJob;
import com.packmaster.common.util.PathSanitizer;
import com.packmaster.common.util.StableJson;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;

import java.io.IOException;
import java.nio.file.Path;
import java.util.*;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

/**
 * Base class for dumpers that export from a Forge registry.
 * Writes each entry once under by_mod/; categories are recorded in index.json
 * (per entry and as category_summary) rather than as copies under categorized/.
 *
 * @param <T> Registry entry type
 */
public abstract class AbstractRegistryDumper<T> implements DatasetDumper {

    @Override
    public boolean requiresWorldContext() {
        return false;
    }

    @Override
    public List<String> getSupportedFilters() {
        List<String> filters = new ArrayList<>(List.of("namespace", "path_contains"));
        if (getCategorizer() != null) {
            filters.add("category");
        }
        return filters;
    }

    /**
     * @return All entries in the registry with their IDs.
     */
    protected abstract Map<ResourceLocation, T> getEntries();

    /**
     * Serialize a single entry to JSON.
     */
    protected abstract JsonObject serializeEntry(ResourceLocation id, T entry);

    /**
     * @return Categorizer, or null if this dataset doesn't support categorization.
     */
    protected abstract Categorizer<T> getCategorizer();

    @Override
    public int estimatedEntries() {
        return getEntries().size();
    }

    /** Below this many entries a dataset is not worth splitting across threads. */
    private static final int SPLIT_THRESHOLD = 256;

    /** What happened to one registry entry. Index entry and error are both null when filtered out. */
    private record EntryOutcome(JsonObject indexEntry, DumpResult.DumpError error, int files) {
        static final EntryOutcome FILTERED = new EntryOutcome(null, null, 0);

        boolean counted() { return this != FILTERED; }
    }

    @Override
    public DumpResult dump(Path outputDir, DumpFilter filter, MinecraftServer server,
                           boolean pretty, boolean dryRun, String runTimestamp) {
        long startTime = System.currentTimeMillis();

        Map<ResourceLocation, T> entries = getEntries();
        Categorizer<T> categorizer = getCategorizer();

        // Sort entries for deterministic output
        List<Map.Entry<ResourceLocation, T>> sorted = entries.entrySet().stream()
                .sorted(Comparator.comparing(e -> e.getKey().toString()))
                .collect(Collectors.toList());

        // Per-entry progress and cancel checks, when DumpRunner is reporting progress.
        // Captured here: the step is thread-local and entries may run on other threads.
        ProgressJob.Step step = ProgressContext.current();
        if (step != null) step.setTotal(sorted.size());

        // On the dump pool, large datasets split their entries across its threads
        // (work stealing balances them against the other datasets). Outcomes land
        // in an array by position, so the index keeps its sorted order.
        EntryOutcome[] outcomes = new EntryOutcome[sorted.size()];
        boolean split = sorted.size() >= SPLIT_THRESHOLD && !isMainThreadOnly() && DumpWorkerThread.current();
        IntStream indices = IntStream.range(0, sorted.size());
        (split ? indices.parallel() : indices).forEach(i -> {
            if (step != null) {
                step.checkCancelled();
                step.advance();
            }
            Map.Entry<ResourceLocation, T> entry = sorted.get(i);
            outcomes[i] = dumpEntry(entry.getKey(), entry.getValue(), categorizer, filter,
                    outputDir, pretty, dryRun, runTimestamp);
        });

        JsonArray indexEntries = new JsonArray();
        List<DumpResult.DumpError> errors = new ArrayList<>();
        int totalEntries = 0;
        int writtenFiles = 0;
        for (EntryOutcome outcome : outcomes) {
            if (!outcome.counted()) continue;
            totalEntries++;
            writtenFiles += outcome.files();
            if (outcome.indexEntry() != null) indexEntries.add(outcome.indexEntry());
            if (outcome.error() != null) errors.add(outcome.error());
        }

        // Write index.json
        if (!dryRun) {
            try {
                writeIndex(outputDir, indexEntries, totalEntries, pretty);
            } catch (IOException e) {
                PackMaster.LOGGER.error("Failed to write index for {}", getDatasetId(), e);
            }

            // Write errors.json if any
            if (!errors.isEmpty()) {
                try {
                    writeErrors(outputDir, errors, pretty);
                } catch (IOException e) {
                    PackMaster.LOGGER.error("Failed to write errors for {}", getDatasetId(), e);
                }
            }
        }

        long duration = System.currentTimeMillis() - startTime;
        return new DumpResult(getDatasetId(), totalEntries, writtenFiles,
                errors.size(), duration, outputDir, errors);
    }

    /**
     * Filters, serializes and writes one entry. Runs on any dump thread. The
     * category is recorded in the entry, its packmaster_meta and index.json; each
     * entry is written once, under by_mod/.
     */
    private EntryOutcome dumpEntry(ResourceLocation id, T value, Categorizer<T> categorizer, DumpFilter filter,
                                   Path outputDir, boolean pretty, boolean dryRun, String runTimestamp) {
        if (!filter.matchesResourceLocation(id)) return EntryOutcome.FILTERED;
        String category = categorizer != null ? categorizer.categorize(value) : null;
        if (category != null && !filter.matchesCategory(category)) return EntryOutcome.FILTERED;

        JsonObject indexEntry = new JsonObject();
        indexEntry.addProperty("id", id.toString());
        indexEntry.addProperty("namespace", id.getNamespace());
        indexEntry.addProperty("path", id.getPath());
        if (category != null) indexEntry.addProperty("category", category);
        if (dryRun) return new EntryOutcome(indexEntry, null, 0);

        try {
            JsonObject json = serializeEntry(id, value);
            // Add packmaster_meta
            JsonObject meta = new JsonObject();
            meta.addProperty("dump_timestamp", runTimestamp);
            meta.addProperty("mc_version", PackIdGenerator.getMinecraftVersion());
            if (category != null) meta.addProperty("category", category);
            json.add("packmaster_meta", meta);

            // Write to by_mod/<namespace>/<path>.json
            Path byModPath = outputDir.resolve("by_mod")
                    .resolve(PathSanitizer.sanitize(id.getNamespace()))
                    .resolve(PathSanitizer.sanitize(id.getPath()) + ".json");
            AtomicFileWriter.write(byModPath, StableJson.toStableJson(json, pretty));

            indexEntry.addProperty("by_mod_path", outputDir.relativize(byModPath).toString().replace('\\', '/'));
            return new EntryOutcome(indexEntry, null, 1);
        } catch (StackOverflowError soe) {
            PackMaster.LOGGER.error("StackOverflowError dumping entry: {} (class: {})",
                    id, value.getClass().getName());
            return new EntryOutcome(null, new DumpResult.DumpError(
                    id.toString(), "StackOverflowError during serialization", "StackOverflowError"), 0);
        } catch (Exception e) {
            PackMaster.LOGGER.error("Failed to dump entry: {}", id, e);
            return new EntryOutcome(null, new DumpResult.DumpError(
                    id.toString(), e.getMessage(), e.getClass().getSimpleName()), 0);
        }
    }

    private void writeIndex(Path outputDir, JsonArray entries, int totalCount,
                            boolean pretty) throws IOException {
        JsonObject index = new JsonObject();
        index.addProperty("dataset", getDatasetId());
        index.addProperty("total_count", totalCount);
        index.add("entries", entries);

        // Add category summary if categorizer exists
        Categorizer<T> cat = getCategorizer();
        if (cat != null) {
            Map<String, Integer> categoryCounts = new LinkedHashMap<>();
            for (var e : entries) {
                String category = e.getAsJsonObject().has("category")
                        ? e.getAsJsonObject().get("category").getAsString()
                        : "uncategorized";
                categoryCounts.merge(category, 1, Integer::sum);
            }
            JsonObject catSummary = new JsonObject();
            categoryCounts.entrySet().stream()
                    .sorted(Map.Entry.comparingByKey())
                    .forEach(entry -> catSummary.addProperty(entry.getKey(), entry.getValue()));
            index.add("category_summary", catSummary);
        }

        // Namespace summary
        Map<String, Integer> nsCounts = new LinkedHashMap<>();
        for (var e : entries) {
            JsonObject obj = e.getAsJsonObject();
            JsonElement nsElem = obj.get("namespace");
            String ns = nsElem != null ? nsElem.getAsString() : "unknown";
            nsCounts.merge(ns, 1, Integer::sum);
        }
        JsonObject nsSummary = new JsonObject();
        nsCounts.entrySet().stream()
                .sorted(Map.Entry.comparingByKey())
                .forEach(entry -> nsSummary.addProperty(entry.getKey(), entry.getValue()));
        index.add("namespace_summary", nsSummary);

        AtomicFileWriter.write(outputDir.resolve("index.json"),
                StableJson.toStableJson(index, pretty));
    }

    private void writeErrors(Path outputDir, List<DumpResult.DumpError> errors,
                             boolean pretty) throws IOException {
        JsonArray arr = new JsonArray();
        for (DumpResult.DumpError err : errors) {
            JsonObject obj = new JsonObject();
            obj.addProperty("id", err.getEntryId());
            obj.addProperty("error", err.getMessage());
            obj.addProperty("exception_type", err.getExceptionType());
            arr.add(obj);
        }
        JsonObject root = new JsonObject();
        root.addProperty("total_errors", errors.size());
        root.add("errors", arr);

        AtomicFileWriter.write(outputDir.resolve("errors.json"),
                StableJson.toStableJson(root, pretty));
    }
}
