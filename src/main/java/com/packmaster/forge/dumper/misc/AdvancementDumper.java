package com.packmaster.forge.dumper.misc;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.mojang.serialization.JsonOps;
import com.packmaster.PackMaster;
import com.packmaster.common.dump.DatasetDumper;
import com.packmaster.common.dump.DumpFilter;
import com.packmaster.common.dump.DumpResult;
import com.packmaster.common.io.AtomicFileWriter;
import com.packmaster.common.util.ItemStackSerializer;
import com.packmaster.common.util.PathSanitizer;
import com.packmaster.common.util.StableJson;
import net.minecraft.advancements.Advancement;
import net.minecraft.advancements.AdvancementHolder;
import net.minecraft.advancements.AdvancementRewards;
import net.minecraft.advancements.Criterion;
import net.minecraft.advancements.DisplayInfo;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.RegistryOps;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.ServerAdvancementManager;

import java.io.IOException;
import java.nio.file.Path;
import java.util.*;

public final class AdvancementDumper implements DatasetDumper {
    @Override public String getDatasetId() { return "advancements"; }
    @Override public String getDescription() {
        return "All registered advancements with criteria (trigger and conditions), requirements, rewards, "
                + "and display information.";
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

        ServerAdvancementManager manager = server.getAdvancements();
        // RegistryOps so registry-backed values in trigger conditions (items, entities,
        // biomes, structures...) encode as ids, exactly as in datapack JSON.
        RegistryOps<JsonElement> ops = RegistryOps.create(JsonOps.INSTANCE, server.registryAccess());
        List<AdvancementHolder> holders = new ArrayList<>(manager.getAllAdvancements());
        holders.sort(Comparator.comparing(holder -> holder.id().toString()));

        Map<ResourceLocation, List<ResourceLocation>> children = new TreeMap<>();
        for (AdvancementHolder holder : holders) {
            holder.value().parent().ifPresent(parent ->
                    children.computeIfAbsent(parent, ignored -> new ArrayList<>()).add(holder.id()));
        }

        JsonArray indexEntries = new JsonArray();
        int total = 0;
        int written = 0;
        for (AdvancementHolder holder : holders) {
            ResourceLocation id = holder.id();
            if (!filter.matchesResourceLocation(id)) continue;
            total++;

            JsonObject indexEntry = new JsonObject();
            indexEntry.addProperty("id", id.toString());
            indexEntry.addProperty("namespace", id.getNamespace());
            indexEntry.addProperty("criteria_count", holder.value().criteria().size());
            JsonArray triggers = new JsonArray();
            holder.value().criteria().values().stream().map(AdvancementDumper::triggerId)
                    .distinct().sorted().forEach(triggers::add);
            indexEntry.add("triggers", triggers);

            if (dryRun) {
                indexEntries.add(indexEntry);
                continue;
            }

            try {
                JsonObject json = serialize(holder, children.getOrDefault(id, List.of()), ops, runTimestamp);
                Path file = outputDir.resolve(PathSanitizer.sanitize(id.getNamespace()))
                        .resolve(PathSanitizer.sanitize(id.getPath()) + ".json");
                AtomicFileWriter.write(file, StableJson.toStableJson(json, pretty));
                written++;

                holder.value().display().ifPresent(display -> {
                    indexEntry.addProperty("title", display.getTitle().getString());
                    indexEntry.addProperty("frame", display.getType().toString().toLowerCase(Locale.ROOT));
                });
                indexEntries.add(indexEntry);
            } catch (RuntimeException | IOException exception) {
                PackMaster.LOGGER.error("Failed to export advancement {}", id, exception);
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
                JsonObject namespaces = new JsonObject();
                Map<String, Integer> counts = new TreeMap<>();
                for (var entry : indexEntries) {
                    String namespace = entry.getAsJsonObject().get("namespace").getAsString();
                    counts.merge(namespace, 1, Integer::sum);
                }
                counts.forEach(namespaces::addProperty);
                index.add("namespace_summary", namespaces);
                AtomicFileWriter.write(outputDir.resolve("index.json"), StableJson.toStableJson(index, pretty));
            } catch (IOException exception) {
                errors.add(new DumpResult.DumpError("index", exception.getMessage(),
                        exception.getClass().getSimpleName()));
            }
        }
        return new DumpResult(getDatasetId(), total, dryRun ? 0 : written, errors.size(),
                System.currentTimeMillis() - started, outputDir, errors);
    }

    private static JsonObject serialize(AdvancementHolder holder, List<ResourceLocation> children,
                                        RegistryOps<JsonElement> ops, String runTimestamp) {
        ResourceLocation id = holder.id();
        Advancement advancement = holder.value();
        JsonObject json = new JsonObject();
        json.addProperty("id", id.toString());
        json.addProperty("namespace", id.getNamespace());
        json.addProperty("path", id.getPath());
        json.addProperty("sends_telemetry_event", advancement.sendsTelemetryEvent());
        advancement.parent().ifPresent(parent -> json.addProperty("parent", parent.toString()));
        advancement.name().ifPresent(name -> json.addProperty("name", name.getString()));

        advancement.display().ifPresent(display -> addDisplay(json, display));

        JsonObject criteria = new JsonObject();
        new TreeMap<>(advancement.criteria()).forEach((name, criterion) ->
                criteria.add(name, serializeCriterion(criterion, ops)));
        json.addProperty("criteria_count", advancement.criteria().size());
        json.add("criteria", criteria);

        JsonArray requirements = new JsonArray();
        for (List<String> group : advancement.requirements().requirements()) {
            JsonArray values = new JsonArray();
            group.forEach(values::add);
            requirements.add(values);
        }
        json.addProperty("requirement_group_count", requirements.size());
        json.add("requirements", requirements);

        addRewards(json, advancement.rewards());
        if (!children.isEmpty()) {
            JsonArray childIds = new JsonArray();
            children.stream().sorted().forEach(child -> childIds.add(child.toString()));
            json.addProperty("children_count", children.size());
            json.add("children", childIds);
        }

        JsonObject meta = new JsonObject();
        meta.addProperty("dump_timestamp", runTimestamp);
        meta.addProperty("source", "server_advancement_manager");
        json.add("packmaster_meta", meta);
        return json;
    }

    /**
     * A criterion as datapack JSON: {@code {"trigger": id, "conditions": {...}}}. Both keys are
     * always present; {@code conditions} is empty for triggers without conditions. If the
     * trigger's codec cannot encode the instance, the trigger id is still written and the
     * failure is recorded in {@code conditions_error}.
     */
    private static JsonObject serializeCriterion(Criterion<?> criterion, RegistryOps<JsonElement> ops) {
        JsonObject out = new JsonObject();
        try {
            JsonElement encoded = Criterion.CODEC.encodeStart(ops, criterion).getOrThrow();
            if (encoded.isJsonObject()) out = encoded.getAsJsonObject().deepCopy();
        } catch (RuntimeException | StackOverflowError e) {
            out.addProperty("conditions_error", String.valueOf(e.getMessage()));
        }
        if (!out.has("trigger")) out.addProperty("trigger", triggerId(criterion));
        if (!out.has("conditions")) out.add("conditions", new JsonObject());
        return out;
    }

    private static String triggerId(Criterion<?> criterion) {
        ResourceLocation id = BuiltInRegistries.TRIGGER_TYPES.getKey(criterion.trigger());
        return id != null ? id.toString() : criterion.trigger().getClass().getName();
    }

    private static void addDisplay(JsonObject json, DisplayInfo display) {
        JsonObject out = new JsonObject();
        out.addProperty("title", display.getTitle().getString());
        out.addProperty("description", display.getDescription().getString());
        out.addProperty("frame", display.getType().toString().toLowerCase(Locale.ROOT));
        out.addProperty("show_toast", display.shouldShowToast());
        out.addProperty("announce_to_chat", display.shouldAnnounceChat());
        out.addProperty("hidden", display.isHidden());
        if (!display.getIcon().isEmpty()) out.add("icon", ItemStackSerializer.serialize(display.getIcon()));
        display.getBackground().ifPresent(background -> out.addProperty("background", background.toString()));
        out.addProperty("x", display.getX());
        out.addProperty("y", display.getY());
        json.add("display", out);
    }

    private static void addRewards(JsonObject json, AdvancementRewards rewards) {
        JsonObject out = new JsonObject();
        if (rewards.experience() > 0) out.addProperty("experience", rewards.experience());
        if (!rewards.loot().isEmpty()) {
            JsonArray loot = new JsonArray();
            rewards.loot().forEach(key -> loot.add(key.location().toString()));
            out.add("loot", loot);
        }
        if (!rewards.recipes().isEmpty()) {
            JsonArray recipes = new JsonArray();
            rewards.recipes().forEach(recipe -> recipes.add(recipe.toString()));
            out.add("recipes", recipes);
        }
        rewards.function().ifPresent(function -> out.addProperty("function", function.toString()));
        if (!out.isEmpty()) json.add("rewards", out);
    }
}
