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
import net.minecraft.core.Holder;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.enchantment.Enchantment;

import java.io.IOException;
import java.nio.file.Path;
import java.util.*;

/** Exports data-driven 1.21.1 enchantments from the world's dynamic registry access. */
public final class EnchantmentDumper implements DatasetDumper {
    @Override public String getDatasetId() { return "enchantments"; }
    @Override public String getDescription() {
        return "Registered enchantments with levels, item applicability, exclusive sets, and incompatible enchantments.";
    }
    @Override public List<String> getSupportedFilters() { return List.of("namespace", "path_contains"); }
    @Override public boolean requiresWorldContext() { return true; }
    @Override public boolean isMainThreadOnly() { return true; }

    @Override
    public DumpResult dump(Path outputDir, DumpFilter filter, MinecraftServer server,
                           boolean pretty, boolean dryRun, String runTimestamp) {
        long started = System.currentTimeMillis();
        List<DumpResult.DumpError> errors = new ArrayList<>();
        if (server == null) {
            return new DumpResult(getDatasetId(), 0, 0, 0,
                    System.currentTimeMillis() - started, outputDir, errors);
        }

        Registry<Enchantment> registry;
        try {
            registry = server.registryAccess().registryOrThrow(Registries.ENCHANTMENT);
        } catch (RuntimeException exception) {
            errors.add(new DumpResult.DumpError("registry", exception.getMessage(),
                    exception.getClass().getSimpleName()));
            return new DumpResult(getDatasetId(), 0, 0, errors.size(),
                    System.currentTimeMillis() - started, outputDir, errors);
        }

        List<Map.Entry<ResourceLocation, Enchantment>> entries = new ArrayList<>();
        for (var entry : registry.entrySet()) {
            entries.add(Map.entry(entry.getKey().location(), entry.getValue()));
        }
        entries.sort(Map.Entry.comparingByKey());

        Map<ResourceLocation, List<ResourceLocation>> incompatibilities = new TreeMap<>();
        for (int i = 0; i < entries.size(); i++) {
            var a = entries.get(i);
            Holder<Enchantment> ah = registry.wrapAsHolder(a.getValue());
            for (int j = i + 1; j < entries.size(); j++) {
                var b = entries.get(j);
                Holder<Enchantment> bh = registry.wrapAsHolder(b.getValue());
                if (!Enchantment.areCompatible(ah, bh)) {
                    incompatibilities.computeIfAbsent(a.getKey(), ignored -> new ArrayList<>()).add(b.getKey());
                    incompatibilities.computeIfAbsent(b.getKey(), ignored -> new ArrayList<>()).add(a.getKey());
                }
            }
        }

        int total = 0;
        int written = 0;
        JsonArray indexEntries = new JsonArray();
        for (var entry : entries) {
            ResourceLocation id = entry.getKey();
            Enchantment enchantment = entry.getValue();
            if (!filter.matchesResourceLocation(id)) continue;
            total++;

            JsonObject index = new JsonObject();
            index.addProperty("id", id.toString());
            index.addProperty("namespace", id.getNamespace());
            indexEntries.add(index);
            if (dryRun) continue;

            try {
                JsonObject json = serialize(id, enchantment, registry,
                        incompatibilities.getOrDefault(id, List.of()), runTimestamp);
                Path file = outputDir.resolve(PathSanitizer.sanitize(id.getNamespace()))
                        .resolve(PathSanitizer.sanitize(id.getPath()) + ".json");
                AtomicFileWriter.write(file, StableJson.toStableJson(json, pretty));
                written++;
            } catch (RuntimeException | IOException exception) {
                PackMaster.LOGGER.error("Failed to export enchantment {}", id, exception);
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

    private static JsonObject serialize(ResourceLocation id, Enchantment enchantment,
                                        Registry<Enchantment> registry,
                                        List<ResourceLocation> incompatible, String runTimestamp) {
        JsonObject json = new JsonObject();
        json.addProperty("id", id.toString());
        json.addProperty("namespace", id.getNamespace());
        json.addProperty("path", id.getPath());

        Holder<Enchantment> holder = registry.wrapAsHolder(enchantment);
        try {
            json.addProperty("display_name", Enchantment.getFullname(holder, 1).getString());
        } catch (RuntimeException exception) {
            json.addProperty("display_name", id.getPath());
        }
        json.addProperty("min_level", enchantment.getMinLevel());
        json.addProperty("max_level", enchantment.getMaxLevel());
        json.addProperty("weight", enchantment.definition().weight());
        json.addProperty("anvil_cost", enchantment.definition().anvilCost());

        JsonArray slots = new JsonArray();
        enchantment.definition().slots().forEach(slot -> slots.add(slot.toString()));
        json.add("equipment_slots", slots);

        JsonArray supported = new JsonArray();
        for (Holder<Item> item : enchantment.definition().supportedItems()) {
            ResourceLocation itemId = net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(item.value());
            if (itemId != null) supported.add(itemId.toString());
        }
        json.add("supported_items", supported);

        JsonArray exclusive = new JsonArray();
        for (Holder<Enchantment> other : enchantment.exclusiveSet()) {
            other.unwrapKey().ifPresent(key -> exclusive.add(key.location().toString()));
        }
        json.add("exclusive_set", exclusive);

        JsonArray incompatibleJson = new JsonArray();
        incompatible.forEach(value -> incompatibleJson.add(value.toString()));
        json.add("incompatible_with", incompatibleJson);

        JsonObject meta = new JsonObject();
        meta.addProperty("dump_timestamp", runTimestamp);
        meta.addProperty("registry_model", "data_driven");
        json.add("packmaster_meta", meta);
        return json;
    }
}
