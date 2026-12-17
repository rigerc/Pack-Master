package com.packmaster.forge.dumper.misc;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.packmaster.PackMaster;
import com.packmaster.common.dump.DatasetDumper;
import com.packmaster.common.dump.DumpFilter;
import com.packmaster.common.dump.DumpResult;
import com.packmaster.common.io.AtomicFileWriter;
import com.packmaster.common.util.PathSanitizer;
import com.packmaster.common.util.StableJson;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.entity.decoration.PaintingVariant;

import java.io.IOException;
import java.nio.file.Path;
import java.util.*;

/** Exports data-driven painting variants from the active registry access. */
public final class PaintingVariantDumper implements DatasetDumper {
    @Override public String getDatasetId() { return "painting_variants"; }
    @Override public String getDescription() { return "All registered painting variants with width and height."; }
    @Override public List<String> getSupportedFilters() { return List.of("namespace", "path_contains"); }
    @Override public boolean requiresWorldContext() { return true; }
    @Override public boolean isMainThreadOnly() { return true; }

    @Override
    public DumpResult dump(Path outputDir, DumpFilter filter, MinecraftServer server,
                           boolean pretty, boolean dryRun, String runTimestamp) {
        long started = System.currentTimeMillis();
        List<DumpResult.DumpError> errors = new ArrayList<>();
        if (server == null) return new DumpResult(getDatasetId(), 0, 0, 0,
                System.currentTimeMillis() - started, outputDir, errors);

        Registry<PaintingVariant> registry;
        try {
            registry = server.registryAccess().registryOrThrow(Registries.PAINTING_VARIANT);
        } catch (RuntimeException exception) {
            errors.add(new DumpResult.DumpError("registry", exception.getMessage(),
                    exception.getClass().getSimpleName()));
            return new DumpResult(getDatasetId(), 0, 0, errors.size(),
                    System.currentTimeMillis() - started, outputDir, errors);
        }

        List<Map.Entry<ResourceLocation, PaintingVariant>> entries = new ArrayList<>();
        for (var entry : registry.entrySet()) entries.add(Map.entry(entry.getKey().location(), entry.getValue()));
        entries.sort(Map.Entry.comparingByKey());

        int total = 0;
        int written = 0;
        JsonArray indexEntries = new JsonArray();
        for (var entry : entries) {
            ResourceLocation id = entry.getKey();
            if (!filter.matchesResourceLocation(id)) continue;
            total++;
            JsonObject index = new JsonObject();
            index.addProperty("id", id.toString());
            index.addProperty("namespace", id.getNamespace());
            indexEntries.add(index);
            if (dryRun) continue;

            try {
                PaintingVariant variant = entry.getValue();
                JsonObject json = new JsonObject();
                json.addProperty("id", id.toString());
                json.addProperty("namespace", id.getNamespace());
                json.addProperty("path", id.getPath());
                json.addProperty("width_pixels", variant.width());
                json.addProperty("height_pixels", variant.height());
                json.addProperty("blocks_wide", variant.width() / 16);
                json.addProperty("blocks_tall", variant.height() / 16);
                JsonObject meta = new JsonObject();
                meta.addProperty("dump_timestamp", runTimestamp);
                meta.addProperty("registry_model", "data_driven");
                json.add("packmaster_meta", meta);

                Path file = outputDir.resolve(PathSanitizer.sanitize(id.getNamespace()))
                        .resolve(PathSanitizer.sanitize(id.getPath()) + ".json");
                AtomicFileWriter.write(file, StableJson.toStableJson(json, pretty));
                written++;
            } catch (RuntimeException | IOException exception) {
                PackMaster.LOGGER.error("Failed to export painting variant {}", id, exception);
                errors.add(new DumpResult.DumpError(id.toString(), exception.getMessage(),
                        exception.getClass().getSimpleName()));
            }
        }

        if (!dryRun) {
            try {
                JsonObject index = new JsonObject();
                index.addProperty("dataset", getDatasetId());
                index.addProperty("total_count", total);
                index.add("entries", indexEntries);
                AtomicFileWriter.write(outputDir.resolve("index.json"), StableJson.toStableJson(index, pretty));
            } catch (IOException exception) {
                errors.add(new DumpResult.DumpError("index", exception.getMessage(),
                        exception.getClass().getSimpleName()));
            }
        }
        return new DumpResult(getDatasetId(), total, dryRun ? 0 : written, errors.size(),
                System.currentTimeMillis() - started, outputDir, errors);
    }
}
