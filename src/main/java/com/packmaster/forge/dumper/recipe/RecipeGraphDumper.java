package com.packmaster.forge.dumper.recipe;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.packmaster.PackMaster;
import com.packmaster.common.config.PackMasterConfig;
import com.packmaster.common.dump.DatasetDumper;
import com.packmaster.common.dump.DumpFilter;
import com.packmaster.common.dump.DumpResult;
import com.packmaster.common.io.AtomicFileWriter;
import com.packmaster.common.recipe.ProgressionTierAnalyzer;
import com.packmaster.common.recipe.RecipeDefinition;
import com.packmaster.common.recipe.RecipeGraph;
import com.packmaster.common.recipe.RecipeIngredientGroup;
import com.packmaster.common.recipe.RecipeOutput;
import com.packmaster.common.util.StableJson;
import com.packmaster.neoforge.recipe.RecipeGraphRuntimeAdapter;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Exports a normalized recipe graph and explainable progression tier analysis. */
public final class RecipeGraphDumper implements DatasetDumper {
    @Override public String getDatasetId() { return "recipe_graph"; }

    @Override public String getDescription() {
        return "Normalized recipe graph with producer/consumer indexes, bounded dependency analysis, and explainable progression tiers.";
    }

    @Override public List<String> getSupportedFilters() { return List.of(); }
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

        RecipeGraph graph;
        try {
            graph = RecipeGraphRuntimeAdapter.snapshot(server);
        } catch (RuntimeException exception) {
            errors.add(new DumpResult.DumpError("recipe_graph", exception.getMessage(),
                    exception.getClass().getSimpleName()));
            return new DumpResult(getDatasetId(), 0, 0, errors.size(),
                    System.currentTimeMillis() - started, outputDir, errors);
        }

        if (dryRun) {
            return new DumpResult(getDatasetId(), graph.recipesById().size(), 0, 0,
                    System.currentTimeMillis() - started, outputDir, errors);
        }

        try {
            JsonObject root = new JsonObject();
            root.addProperty("schema_version", 1);
            root.addProperty("dataset", getDatasetId());
            root.addProperty("recipe_count", graph.recipesById().size());
            root.addProperty("item_count", graph.itemIds().size());

            JsonArray recipes = new JsonArray();
            for (RecipeDefinition recipe : graph.recipesById().values()) {
                JsonObject item = new JsonObject();
                item.addProperty("id", recipe.recipeId());
                item.addProperty("type", recipe.recipeType());
                item.addProperty("namespace", recipe.namespace());
                item.addProperty("source", recipe.source());
                item.addProperty("completeness", recipe.completeness().name().toLowerCase());

                JsonArray inputs = new JsonArray();
                for (RecipeIngredientGroup group : recipe.inputs()) {
                    JsonObject input = new JsonObject();
                    input.addProperty("count", group.count());
                    if (group.tagId() != null) input.addProperty("tag", group.tagId());
                    if (group.sourceDefinition() != null) input.addProperty("source_definition", group.sourceDefinition());
                    JsonArray alternatives = new JsonArray();
                    group.alternatives().forEach(alternatives::add);
                    input.add("alternatives", alternatives);
                    inputs.add(input);
                }
                item.add("inputs", inputs);

                JsonArray outputs = new JsonArray();
                for (RecipeOutput output : recipe.outputs()) {
                    JsonObject result = new JsonObject();
                    result.addProperty("item", output.itemId());
                    result.addProperty("count", output.count());
                    outputs.add(result);
                }
                item.add("outputs", outputs);

                JsonArray stations = new JsonArray();
                recipe.stationIds().forEach(stations::add);
                item.add("stations", stations);
                JsonArray unlocks = new JsonArray();
                recipe.unlockIds().forEach(unlocks::add);
                item.add("unlocks", unlocks);
                recipes.add(item);
            }
            root.add("recipes", recipes);

            JsonObject indexes = new JsonObject();
            JsonObject producers = new JsonObject();
            JsonObject consumers = new JsonObject();
            for (String itemId : graph.itemIds()) {
                JsonArray producedBy = new JsonArray();
                graph.recipesProducing(itemId).forEach(recipe -> producedBy.add(recipe.recipeId()));
                producers.add(itemId, producedBy);

                JsonArray usedBy = new JsonArray();
                graph.recipesUsing(itemId).forEach(recipe -> usedBy.add(recipe.recipeId()));
                consumers.add(itemId, usedBy);
            }
            indexes.add("producers", producers);
            indexes.add("consumers", consumers);
            root.add("indexes", indexes);

            Set<String> foundations = new HashSet<>(PackMasterConfig.FOUNDATIONAL_ITEMS.get());
            Map<String, Integer> declared = new HashMap<>();
            for (String entry : PackMasterConfig.DECLARED_ITEM_TIERS.get()) {
                int separator = entry.lastIndexOf('=');
                if (separator <= 0) continue;
                try {
                    declared.put(entry.substring(0, separator), Integer.parseInt(entry.substring(separator + 1)));
                } catch (NumberFormatException ignored) {
                    // Config validation normally prevents this; malformed legacy values are skipped.
                }
            }

            ProgressionTierAnalyzer.Analysis tiers =
                    ProgressionTierAnalyzer.analyze(graph, foundations, declared, ProgressionTierAnalyzer.DEFAULT_LABELS);
            JsonObject tierRoot = new JsonObject();
            JsonArray assignments = new JsonArray();
            tiers.assignments().values().forEach(assignment -> {
                JsonObject entry = new JsonObject();
                entry.addProperty("item", assignment.itemId());
                entry.addProperty("tier", assignment.tier());
                entry.addProperty("label", assignment.label());
                entry.addProperty("minimum_recipe_depth", assignment.minimumRecipeDepth());
                entry.addProperty("source", assignment.source());
                entry.addProperty("confidence", assignment.confidence());
                JsonArray evidence = new JsonArray();
                assignment.evidence().forEach(evidence::add);
                entry.add("evidence", evidence);
                JsonArray warnings = new JsonArray();
                assignment.warnings().forEach(warnings::add);
                entry.add("warnings", warnings);
                assignments.add(entry);
            });
            tierRoot.add("assignments", assignments);
            JsonArray unclassified = new JsonArray();
            tiers.unclassifiedItems().forEach(unclassified::add);
            tierRoot.add("unclassified_items", unclassified);
            JsonArray cycles = new JsonArray();
            tiers.cycles().forEach(cycle -> {
                JsonArray values = new JsonArray();
                cycle.forEach(values::add);
                cycles.add(values);
            });
            tierRoot.add("cycles", cycles);
            root.add("progression", tierRoot);

            JsonObject metadata = new JsonObject();
            metadata.addProperty("dump_timestamp", runTimestamp);
            metadata.addProperty("minecraft_version", "1.21.1");
            metadata.addProperty("recipe_graph_schema", 1);
            root.add("packmaster_meta", metadata);

            AtomicFileWriter.write(outputDir.resolve("recipe_graph.json"), StableJson.toStableJson(root, pretty));
            JsonObject index = new JsonObject();
            index.addProperty("dataset", getDatasetId());
            index.addProperty("recipe_count", graph.recipesById().size());
            index.addProperty("item_count", graph.itemIds().size());
            index.addProperty("unclassified_item_count", tiers.unclassifiedItems().size());
            AtomicFileWriter.write(outputDir.resolve("index.json"), StableJson.toStableJson(index, pretty));
        } catch (IOException | RuntimeException exception) {
            PackMaster.LOGGER.error("Failed to export recipe graph", exception);
            errors.add(new DumpResult.DumpError("recipe_graph", exception.getMessage(),
                    exception.getClass().getSimpleName()));
        }

        int files = errors.isEmpty() ? 2 : 0;
        return new DumpResult(getDatasetId(), graph.recipesById().size(), files, errors.size(),
                System.currentTimeMillis() - started, outputDir, errors);
    }
}
