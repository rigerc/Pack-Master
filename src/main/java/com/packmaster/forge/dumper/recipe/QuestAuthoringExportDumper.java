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
import com.packmaster.common.recipe.RecipeGraphBuilder;
import com.packmaster.common.recipe.RecipeIngredientGroup;
import com.packmaster.common.recipe.RecipeOutput;
import com.packmaster.common.util.StableJson;
import com.packmaster.neoforge.recipe.RecipeGraphRuntimeAdapter;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;

import java.io.IOException;
import java.nio.file.Path;
import java.util.*;

/**
 * Target-agnostic quest-authoring export preset. It exports a schema and content
 * catalog for external quest systems; it does not create quests or write into them.
 */
public final class QuestAuthoringExportDumper implements DatasetDumper {
    @Override public String getDatasetId() { return "quest_authoring"; }
    @Override public String getDescription() {
        return "Quest-authoring schema, recipe/progression catalog, graph, and validation diagnostics.";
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

        RecipeGraph graph;
        try {
            RecipeGraph fullGraph = RecipeGraphRuntimeAdapter.snapshot(server);
            List<RecipeDefinition> selected = fullGraph.recipesById().values().stream()
                    .filter(recipe -> filter.matchesResourceLocation(ResourceLocation.parse(recipe.recipeId())))
                    .toList();
            graph = RecipeGraphBuilder.build(selected);
        } catch (RuntimeException exception) {
            errors.add(new DumpResult.DumpError("recipe_catalog", exception.getMessage(),
                    exception.getClass().getSimpleName()));
            return new DumpResult(getDatasetId(), 0, 0, errors.size(),
                    System.currentTimeMillis() - started, outputDir, errors);
        }

        if (dryRun) {
            return new DumpResult(getDatasetId(), graph.recipesById().size(), 0, 0,
                    System.currentTimeMillis() - started, outputDir, errors);
        }

        try {
            ProgressionTierAnalyzer.Analysis tiers = analyze(graph);
            JsonObject graphJson = serializeGraph(graph, tiers, runTimestamp);
            JsonObject catalog = serializeCatalog(graph, tiers);
            JsonObject validation = serializeValidation(graph, tiers, runTimestamp);

            AtomicFileWriter.write(outputDir.resolve("quest.schema.json"),
                    StableJson.toStableJson(createQuestSchema(), pretty));
            AtomicFileWriter.write(outputDir.resolve("objective_types.json"),
                    StableJson.toStableJson(createObjectiveTypes(), pretty));
            AtomicFileWriter.write(outputDir.resolve("reward_types.json"),
                    StableJson.toStableJson(createRewardTypes(), pretty));
            AtomicFileWriter.write(outputDir.resolve("recipe_graph.json"),
                    StableJson.toStableJson(graphJson, pretty));
            AtomicFileWriter.write(outputDir.resolve("catalog.json"),
                    StableJson.toStableJson(catalog, pretty));
            AtomicFileWriter.write(outputDir.resolve("validation_report.json"),
                    StableJson.toStableJson(validation, pretty));

            JsonObject index = new JsonObject();
            index.addProperty("dataset", getDatasetId());
            index.addProperty("schema_version", 1);
            index.addProperty("target_agnostic", true);
            index.addProperty("quest_instances_exported", 0);
            index.addProperty("recipe_count", graph.recipesById().size());
            index.addProperty("item_count", graph.itemIds().size());
            JsonArray files = new JsonArray();
            List.of("quest.schema.json", "objective_types.json", "reward_types.json",
                    "recipe_graph.json", "catalog.json", "validation_report.json").forEach(files::add);
            index.add("files", files);
            index.addProperty("dump_timestamp", runTimestamp);
            AtomicFileWriter.write(outputDir.resolve("index.json"), StableJson.toStableJson(index, pretty));
        } catch (IOException | RuntimeException exception) {
            PackMaster.LOGGER.error("Failed to create quest-authoring export", exception);
            errors.add(new DumpResult.DumpError("quest_authoring", exception.getMessage(),
                    exception.getClass().getSimpleName()));
        }

        return new DumpResult(getDatasetId(), graph.recipesById().size(), errors.isEmpty() ? 7 : 0,
                errors.size(), System.currentTimeMillis() - started, outputDir, errors);
    }

    /** In-memory, read-only MCP preview using the exact same schema/catalog serializers as file export. */
    public static JsonObject schemaPreview() {
        JsonObject preview = new JsonObject();
        preview.add("quest_schema", createQuestSchema());
        preview.add("objective_types", createObjectiveTypes());
        preview.add("reward_types", createRewardTypes());
        preview.addProperty("quest_instances_exported", 0);
        return preview;
    }

    /** Builds the complete quest-authoring export payload without writing to disk. */
    public static JsonObject preview(RecipeGraph graph, String timestamp) {
        ProgressionTierAnalyzer.Analysis tiers = analyze(graph);
        JsonObject preview = schemaPreview();
        preview.add("recipe_graph", serializeGraph(graph, tiers, timestamp));
        preview.add("catalog", serializeCatalog(graph, tiers));
        preview.add("validation_report", serializeValidation(graph, tiers, timestamp));
        return preview;
    }

    private static ProgressionTierAnalyzer.Analysis analyze(RecipeGraph graph) {
        Set<String> foundations = new HashSet<>(PackMasterConfig.FOUNDATIONAL_ITEMS.get());
        Map<String, Integer> declared = new HashMap<>();
        for (String entry : PackMasterConfig.DECLARED_ITEM_TIERS.get()) {
            int separator = entry.lastIndexOf('=');
            if (separator <= 0) continue;
            try {
                declared.put(entry.substring(0, separator), Integer.parseInt(entry.substring(separator + 1)));
            } catch (NumberFormatException ignored) {
                // Invalid config entries are ignored; validation reports unknown values separately.
            }
        }
        return ProgressionTierAnalyzer.analyze(
                graph, foundations, declared, ProgressionTierAnalyzer.DEFAULT_LABELS);
    }

    private static JsonObject createQuestSchema() {
        JsonObject schema = new JsonObject();
        schema.addProperty("$schema", "https://json-schema.org/draft/2020-12/schema");
        schema.addProperty("title", "Pack Master target-agnostic quest definition");
        schema.addProperty("type", "object");
        schema.addProperty("additionalProperties", false);

        JsonArray required = new JsonArray();
        required.add("schema_version");
        required.add("id");
        required.add("objectives");
        schema.add("required", required);

        JsonObject properties = new JsonObject();
        properties.add("schema_version", integerSchema(1, 1));
        properties.add("id", stringSchema("Resource location or downstream quest identifier"));
        properties.add("title", stringSchema("Human-readable quest title"));
        properties.add("description", stringSchema("Quest description"));
        properties.add("completion", enumSchema("all", "any"));
        properties.add("objectives", arraySchema(createObjectiveSchema()));
        properties.add("rewards", arraySchema(createRewardSchema()));
        properties.add("metadata", objectSchema());
        schema.add("properties", properties);
        return schema;
    }

    private static JsonObject createObjectiveSchema() {
        JsonObject objective = objectSchema();
        JsonArray required = new JsonArray();
        required.add("id");
        required.add("type");
        required.add("target");
        objective.add("required", required);

        JsonObject properties = new JsonObject();
        properties.add("id", stringSchema("Stable objective identifier within this quest"));
        properties.add("type", stringSchema("Objective type from objective_types.json or a downstream extension"));
        properties.add("target", createTargetSchema());
        properties.add("count", integerSchema(1, null));
        properties.add("depends_on", arraySchema(stringSchema("Objective identifier")));
        properties.add("metadata", objectSchema());
        objective.add("properties", properties);
        return objective;
    }

    private static JsonObject createRewardSchema() {
        JsonObject reward = objectSchema();
        JsonArray required = new JsonArray();
        required.add("type");
        reward.add("required", required);

        JsonObject properties = new JsonObject();
        properties.add("type", stringSchema("Reward type from reward_types.json or a downstream extension"));
        properties.add("target", createTargetSchema());
        properties.add("count", integerSchema(1, null));
        properties.add("metadata", objectSchema());
        reward.add("properties", properties);
        return reward;
    }

    private static JsonObject createTargetSchema() {
        JsonObject target = objectSchema();
        JsonArray required = new JsonArray();
        required.add("kind");
        required.add("id");
        target.add("required", required);
        JsonObject properties = new JsonObject();
        properties.add("kind", stringSchema("Target domain, e.g. item, entity, dimension, location, recipe, or custom"));
        properties.add("id", stringSchema("Identifier interpreted by the downstream quest system"));
        target.add("properties", properties);
        return target;
    }

    private static JsonObject createObjectiveTypes() {
        JsonObject root = new JsonObject();
        root.addProperty("schema_version", 1);
        JsonArray types = new JsonArray();
        addType(types, "acquire", "Obtain a target", "item");
        addType(types, "produce", "Craft or produce a target", "item");
        addType(types, "consume", "Consume or submit a target", "item");
        addType(types, "visit", "Visit a target location or dimension", "location");
        addType(types, "defeat", "Defeat a target entity", "entity");
        addType(types, "complete", "Complete a target advancement, task, or external objective", "custom");
        addType(types, "custom", "Downstream-defined objective with an arbitrary target", "custom");
        root.add("types", types);
        return root;
    }

    private static JsonObject createRewardTypes() {
        JsonObject root = new JsonObject();
        root.addProperty("schema_version", 1);
        JsonArray types = new JsonArray();
        addType(types, "item", "Grant an item stack", "item");
        addType(types, "experience", "Grant experience points", "number");
        addType(types, "command", "Describe a command reward for a trusted downstream executor", "command");
        addType(types, "unlock_recipe", "Unlock a recipe", "recipe");
        addType(types, "custom", "Downstream-defined reward", "custom");
        root.add("types", types);
        return root;
    }

    private static void addType(JsonArray types, String id, String description, String targetKind) {
        JsonObject type = new JsonObject();
        type.addProperty("id", id);
        type.addProperty("description", description);
        type.addProperty("target_kind", targetKind);
        type.addProperty("target_agnostic", true);
        types.add(type);
    }

    private static JsonObject serializeGraph(RecipeGraph graph,
                                             ProgressionTierAnalyzer.Analysis tiers,
                                             String timestamp) {
        JsonObject root = new JsonObject();
        root.addProperty("schema_version", 1);
        root.addProperty("recipe_count", graph.recipesById().size());
        root.addProperty("item_count", graph.itemIds().size());

        JsonArray recipes = new JsonArray();
        for (RecipeDefinition recipe : graph.recipesById().values()) {
            JsonObject item = new JsonObject();
            item.addProperty("id", recipe.recipeId());
            item.addProperty("type", recipe.recipeType());
            item.addProperty("namespace", recipe.namespace());
            item.addProperty("source", recipe.source());
            item.addProperty("completeness", recipe.completeness().name().toLowerCase(Locale.ROOT));

            JsonArray inputs = new JsonArray();
            for (RecipeIngredientGroup group : recipe.inputs()) {
                JsonObject input = new JsonObject();
                input.addProperty("count", group.count());
                if (group.tagId() != null) input.addProperty("tag", group.tagId());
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
            recipes.add(item);
        }
        root.add("recipes", recipes);

        JsonArray tierAssignments = new JsonArray();
        tiers.assignments().values().forEach(assignment -> {
            JsonObject entry = new JsonObject();
            entry.addProperty("item", assignment.itemId());
            entry.addProperty("tier", assignment.tier());
            entry.addProperty("label", assignment.label());
            entry.addProperty("confidence", assignment.confidence());
            JsonArray evidence = new JsonArray();
            assignment.evidence().forEach(evidence::add);
            entry.add("evidence", evidence);
            tierAssignments.add(entry);
        });
        root.add("progression_tiers", tierAssignments);
        root.addProperty("dump_timestamp", timestamp);
        return root;
    }

    private static JsonObject serializeCatalog(RecipeGraph graph,
                                                ProgressionTierAnalyzer.Analysis tiers) {
        JsonObject catalog = new JsonObject();
        catalog.addProperty("schema_version", 1);
        JsonArray items = new JsonArray();
        for (String itemId : graph.itemIds()) {
            JsonObject item = new JsonObject();
            item.addProperty("id", itemId);
            var tier = tiers.assignments().get(itemId);
            if (tier != null) {
                item.addProperty("tier", tier.tier());
                item.addProperty("tier_label", tier.label());
                item.addProperty("tier_confidence", tier.confidence());
            }
            item.addProperty("producer_count", graph.recipesProducing(itemId).size());
            item.addProperty("consumer_count", graph.recipesUsing(itemId).size());
            items.add(item);
        }
        catalog.add("items", items);

        TreeSet<String> recipeTypes = new TreeSet<>();
        TreeSet<String> tags = new TreeSet<>();
        for (RecipeDefinition recipe : graph.recipesById().values()) {
            recipeTypes.add(recipe.recipeType());
            recipe.inputs().stream().map(RecipeIngredientGroup::tagId)
                    .filter(Objects::nonNull).forEach(tags::add);
        }
        JsonArray types = new JsonArray();
        recipeTypes.forEach(types::add);
        catalog.add("recipe_types", types);
        JsonArray tagArray = new JsonArray();
        tags.forEach(tagArray::add);
        catalog.add("ingredient_tags", tagArray);
        return catalog;
    }

    private static JsonObject serializeValidation(RecipeGraph graph,
                                                   ProgressionTierAnalyzer.Analysis tiers,
                                                   String timestamp) {
        JsonObject report = new JsonObject();
        report.addProperty("schema_version", 1);
        report.addProperty("dump_timestamp", timestamp);
        JsonObject summary = new JsonObject();
        summary.addProperty("recipe_count", graph.recipesById().size());
        summary.addProperty("item_count", graph.itemIds().size());
        summary.addProperty("unclassified_item_count", tiers.unclassifiedItems().size());
        summary.addProperty("cycle_count", tiers.cycles().size());
        summary.addProperty("partial_recipe_count", graph.recipesById().values().stream()
                .filter(recipe -> recipe.completeness() == RecipeDefinition.Completeness.PARTIAL).count());
        summary.addProperty("opaque_recipe_count", graph.recipesById().values().stream()
                .filter(recipe -> recipe.completeness() == RecipeDefinition.Completeness.OPAQUE).count());
        report.add("summary", summary);

        JsonArray diagnostics = new JsonArray();
        graph.recipesById().values().stream()
                .filter(recipe -> recipe.completeness() == RecipeDefinition.Completeness.PARTIAL
                        || recipe.completeness() == RecipeDefinition.Completeness.OPAQUE)
                .forEach(recipe -> {
                    JsonObject diagnostic = new JsonObject();
                    diagnostic.addProperty("code", recipe.completeness() == RecipeDefinition.Completeness.OPAQUE
                            ? "OPAQUE_RECIPE_INPUT" : "PARTIAL_RECIPE_DATA");
                    diagnostic.addProperty("recipe", recipe.recipeId());
                    diagnostic.addProperty("completeness", recipe.completeness().name().toLowerCase(Locale.ROOT));
                    diagnostics.add(diagnostic);
                });

        tiers.unclassifiedItems().forEach(itemId -> {
            JsonObject diagnostic = new JsonObject();
            diagnostic.addProperty("code", "UNCLASSIFIED_ITEM");
            diagnostic.addProperty("item", itemId);
            diagnostics.add(diagnostic);
        });
        tiers.cycles().forEach(cycle -> {
            JsonObject diagnostic = new JsonObject();
            diagnostic.addProperty("code", "RECIPE_DEPENDENCY_CYCLE");
            JsonArray path = new JsonArray();
            cycle.forEach(path::add);
            diagnostic.add("cycle", path);
            diagnostics.add(diagnostic);
        });
        if (PackMasterConfig.FOUNDATIONAL_ITEMS.get().isEmpty()) {
            JsonObject diagnostic = new JsonObject();
            diagnostic.addProperty("code", "NO_FOUNDATIONAL_ITEMS_CONFIGURED");
            diagnostic.addProperty("severity", "warning");
            diagnostics.add(diagnostic);
        }
        report.add("diagnostics", diagnostics);
        return report;
    }

    private static JsonObject objectSchema() {
        JsonObject schema = new JsonObject();
        schema.addProperty("type", "object");
        return schema;
    }

    private static JsonObject stringSchema(String description) {
        JsonObject schema = new JsonObject();
        schema.addProperty("type", "string");
        schema.addProperty("description", description);
        return schema;
    }

    private static JsonObject integerSchema(int minimum, Integer maximum) {
        JsonObject schema = new JsonObject();
        schema.addProperty("type", "integer");
        schema.addProperty("minimum", minimum);
        if (maximum != null) schema.addProperty("maximum", maximum);
        return schema;
    }

    private static JsonObject arraySchema(JsonObject itemSchema) {
        JsonObject schema = new JsonObject();
        schema.addProperty("type", "array");
        schema.add("items", itemSchema);
        return schema;
    }

    private static JsonObject enumSchema(String... values) {
        JsonObject schema = stringSchema("Quest completion aggregation mode");
        JsonArray valuesJson = new JsonArray();
        for (String value : values) valuesJson.add(value);
        schema.add("enum", valuesJson);
        return schema;
    }
}
