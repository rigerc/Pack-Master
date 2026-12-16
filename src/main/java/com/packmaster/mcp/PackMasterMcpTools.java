package com.packmaster.mcp;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.packmaster.common.config.PackMasterConfig;
import com.packmaster.forge.dumper.recipe.QuestAuthoringExportDumper;
import com.packmaster.common.dump.DatasetRegistry;
import com.packmaster.common.recipe.ProgressionTierAnalyzer;
import com.packmaster.common.recipe.RecipeDefinition;
import com.packmaster.common.recipe.RecipeGraph;
import com.packmaster.common.recipe.RecipeGraphQueryService;
import com.packmaster.neoforge.recipe.RecipeGraphRuntimeAdapter;
import dev.watdafawx.mcmcp.GameThread;
import dev.watdafawx.mcmcp.mcp.J;
import dev.watdafawx.mcmcp.mcp.McpServer;
import net.minecraft.server.MinecraftServer;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;

/**
 * Read-only Pack Master tools, resources, and prompts registered on MC-MCP's existing transport.
 * This class deliberately has no file-writing or command-execution capability.
 */
public final class PackMasterMcpTools {
    private static final String SCHEMA_URI = "packmaster://quest-authoring/schema";

    private record Snapshot(RecipeGraph graph, ProgressionTierAnalyzer.Analysis tiers,
                            RecipeGraphQueryService queries) {}

    private PackMasterMcpTools() {}

    public static void register(McpServer mcp, Supplier<MinecraftServer> serverSupplier) {
        mcp.add(new McpServer.Tool("pm_status",
                "Read-only Pack Master status, dataset availability, and live recipe graph counts.",
                J.Schema.of().build(), true, a -> {
                    MinecraftServer server = serverSupplier.get();
                    Map<String, Object> result = new HashMap<>();
                    result.put("mod", "Pack Master");
                    result.put("minecraft", "1.21.1");
                    result.put("server_available", server != null);
                    result.put("datasets", DatasetRegistry.getDatasetIds().stream().sorted().toList());
                    if (server != null) {
                        Snapshot snapshot = snapshot(serverSupplier);
                        result.put("recipe_count", snapshot.graph().recipesById().size());
                        result.put("item_count", snapshot.graph().itemIds().size());
                        result.put("progression_assignments", snapshot.tiers().assignments().size());
                        result.put("unclassified_items", snapshot.tiers().unclassifiedItems().size());
                        result.put("cycle_count", snapshot.tiers().cycles().size());
                    }
                    return result;
                }));

        mcp.add(new McpServer.Tool("pm_datasets",
                "List Pack Master datasets and descriptions. Read-only; does not start a dump or write files.",
                J.Schema.of().build(), true, a -> DatasetRegistry.getAll().stream()
                        .map(d -> Map.of("id", d.getDatasetId(), "description", d.getDescription(),
                                "requires_world", d.requiresWorldContext()))
                        .sorted(java.util.Comparator.comparing(m -> (String) m.get("id"))).toList()));

        mcp.add(new McpServer.Tool("pm_recipe_graph_summary",
                "Summarize the live recipe graph, progression analysis, and cycle diagnostics.",
                J.Schema.of().build(), true, a -> {
                    Snapshot s = snapshot(serverSupplier);
                    return Map.of("recipe_count", s.graph().recipesById().size(),
                            "item_count", s.graph().itemIds().size(),
                            "producer_index_items", s.graph().itemIds().stream()
                                    .filter(id -> !s.graph().recipesProducing(id).isEmpty()).count(),
                            "consumer_index_items", s.graph().itemIds().stream()
                                    .filter(id -> !s.graph().recipesUsing(id).isEmpty()).count(),
                            "progression_assignments", s.tiers().assignments().size(),
                            "unclassified_items", s.tiers().unclassifiedItems(),
                            "cycles", s.tiers().cycles());
                }));

        mcp.add(new McpServer.Tool("pm_recipe_producers",
                "List recipes that produce an item. Ingredient alternatives and output quantities are preserved.",
                J.Schema.of().str("item", "Item resource location, e.g. minecraft:iron_ingot")
                        .required("item").build(), true, a -> {
                    Snapshot s = snapshot(serverSupplier);
                    return s.queries().producers(required(a, "item"));
                }));

        mcp.add(new McpServer.Tool("pm_recipe_consumers",
                "List recipes that consume an item as an ingredient alternative.",
                J.Schema.of().str("item", "Item resource location, e.g. minecraft:iron_ingot")
                        .required("item").build(), true, a -> {
                    Snapshot s = snapshot(serverSupplier);
                    return s.queries().consumers(required(a, "item"));
                }));

        mcp.add(new McpServer.Tool("pm_recipe_dependencies",
                "Traverse bounded upstream or downstream recipe dependencies. AND ingredient groups and OR alternatives remain distinct.",
                J.Schema.of().str("item", "Starting item resource location")
                        .str("direction", "upstream or downstream")
                        .integer("max_depth", "Traversal depth, 1..8")
                        .integer("max_nodes", "Maximum visited item nodes, 1..500")
                        .required("item", "direction").build(), true, a -> {
                    Snapshot s = snapshot(serverSupplier);
                    String item = required(a, "item");
                    String direction = a.has("direction") ? a.get("direction").getAsString() : "upstream";
                    int depth = boundedInt(a, "max_depth", 4, 1, 8);
                    int nodes = boundedInt(a, "max_nodes", 100, 1, 500);
                    Set<String> result = switch (direction) {
                        case "upstream" -> s.queries().upstream(item, depth, nodes);
                        case "downstream" -> s.queries().downstream(item, depth, nodes);
                        default -> throw new McpServer.ToolError("direction must be upstream or downstream");
                    };
                    return Map.of("item", item, "direction", direction, "max_depth", depth,
                            "max_nodes", nodes, "items", result);
                }));

        mcp.add(new McpServer.Tool("pm_production_chains",
                "Build bounded, alternative-aware production chains for a target item.",
                J.Schema.of().str("item", "Target item resource location")
                        .integer("max_depth", "Maximum recipe depth, 0..8")
                        .integer("max_nodes", "Maximum chain nodes, 1..500")
                        .required("item").build(), true, a -> {
                    Snapshot s = snapshot(serverSupplier);
                    return s.queries().productionChains(required(a, "item"),
                            boundedInt(a, "max_depth", 4, 0, 8),
                            boundedInt(a, "max_nodes", 100, 1, 500));
                }));

        mcp.add(new McpServer.Tool("pm_progression_tier",
                "Return the inferred or explicitly declared progression tier, evidence, confidence, and warnings for an item.",
                J.Schema.of().str("item", "Item resource location").required("item").build(), true, a -> {
                    Snapshot s = snapshot(serverSupplier);
                    return s.queries().progressionTier(required(a, "item"))
                            .<Object>map(t -> t).orElse(Map.of("item", required(a, "item"),
                                    "classified", false, "reason", "No tier assignment could be derived."));
                }));

        mcp.add(new McpServer.Tool("pm_quest_authoring_preview",
                "Return the target-agnostic quest schema, objective/reward type catalogs, and current recipe/progression validation summary. Preview only; no files or quests are written.",
                J.Schema.of().build(), true, a -> questPreview(snapshot(serverSupplier))));

        mcp.addResource(new McpServer.Resource("packmaster://status", "Pack Master status",
                "Current Pack Master and live graph status.", "application/json",
                a -> status(serverSupplier)));
        mcp.addResource(new McpServer.Resource("packmaster://datasets", "Pack Master datasets",
                "Dataset identifiers and descriptions; this resource does not execute a dump.", "application/json",
                a -> DatasetRegistry.getAll().stream().map(d -> Map.of("id", d.getDatasetId(),
                        "description", d.getDescription(), "requires_world", d.requiresWorldContext())).toList()));
        mcp.addResource(new McpServer.Resource("packmaster://recipe-graph/summary", "Recipe graph summary",
                "Live recipe graph counts, progression classification, and cycles.", "application/json",
                a -> graphSummary(snapshot(serverSupplier))));
        mcp.addResource(new McpServer.Resource("packmaster://progression", "Progression analysis",
                "Tier assignments with evidence, confidence, warnings, unclassified items, and cycles.", "application/json",
                a -> progression(snapshot(serverSupplier))));
        mcp.addResource(new McpServer.Resource(SCHEMA_URI, "Quest authoring schema",
                "Target-agnostic quest JSON Schema plus objective and reward type catalogs.", "application/json",
                a -> schemaCatalog()));

        mcp.addPrompt(new McpServer.Prompt("pm_analyze_progression",
                "Analyze the recipe and progression evidence for an item using Pack Master's read-only graph tools.",
                List.of(new McpServer.PromptArgument("item", "Target item resource location", true)),
                a -> "Analyze progression for " + required(a, "item")
                        + ". Use pm_recipe_producers, pm_recipe_consumers, pm_recipe_dependencies, pm_production_chains, and pm_progression_tier. Preserve AND/OR ingredient semantics, distinguish unknown data from absent dependencies, and cite tool evidence."));
        mcp.addPrompt(new McpServer.Prompt("pm_design_questline",
                "Draft a target-agnostic questline grounded in the live recipe graph and progression evidence.",
                List.of(new McpServer.PromptArgument("goal", "Desired questline outcome or target item", true),
                        new McpServer.PromptArgument("starting_item", "Optional starting item or acquisition point", false)),
                a -> "Design a target-agnostic questline for goal: " + required(a, "goal")
                        + (a.has("starting_item") ? "; starting point: " + a.get("starting_item").getAsString() : "")
                        + ". First inspect pm_quest_authoring_preview and relevant recipe/progression tools. Use only supported objective types (acquire, produce, consume, visit, defeat, complete, custom) and reward types (item, experience, command, unlock_recipe, custom). Mark assumptions, preserve alternative ingredient routes, and do not claim a quest was installed or written."));
    }

    private static Object status(Supplier<MinecraftServer> supplier) {
        MinecraftServer server = supplier.get();
        Map<String, Object> result = new HashMap<>();
        result.put("server_available", server != null);
        result.put("datasets", DatasetRegistry.getDatasetIds().stream().sorted().toList());
        if (server != null) {
            Snapshot s = snapshot(supplier);
            result.put("recipe_count", s.graph().recipesById().size());
            result.put("item_count", s.graph().itemIds().size());
            result.put("tier_count", s.tiers().assignments().size());
        }
        return result;
    }

    private static Object graphSummary(Snapshot s) {
        return Map.of("recipe_count", s.graph().recipesById().size(), "item_count", s.graph().itemIds().size(),
                "progression_assignments", s.tiers().assignments().size(),
                "unclassified_items", s.tiers().unclassifiedItems(), "cycles", s.tiers().cycles());
    }

    private static Object progression(Snapshot s) {
        return Map.of("assignments", s.tiers().assignments().values(),
                "unclassified_items", s.tiers().unclassifiedItems(), "cycles", s.tiers().cycles());
    }

    private static Snapshot snapshot(Supplier<MinecraftServer> supplier) {
        MinecraftServer server = supplier.get();
        if (server == null) throw new McpServer.ToolError("no active world/server; join a world or start a dedicated server");
        RecipeGraph graph = GameThread.call(server, () -> RecipeGraphRuntimeAdapter.snapshot(server), 20);
        Set<String> foundations = new HashSet<>(PackMasterConfig.FOUNDATIONAL_ITEMS.get());
        Map<String, Integer> declared = new HashMap<>();
        for (String entry : PackMasterConfig.DECLARED_ITEM_TIERS.get()) {
            int split = entry.lastIndexOf('=');
            if (split <= 0) continue;
            try { declared.put(entry.substring(0, split), Integer.parseInt(entry.substring(split + 1))); }
            catch (NumberFormatException ignored) { }
        }
        ProgressionTierAnalyzer.Analysis tiers = ProgressionTierAnalyzer.analyze(
                graph, foundations, declared, ProgressionTierAnalyzer.DEFAULT_LABELS);
        return new Snapshot(graph, tiers, new RecipeGraphQueryService(graph, tiers));
    }

    private static Object questPreview(Snapshot s) {
        JsonObject preview = QuestAuthoringExportDumper.preview(s.graph(), java.time.Instant.now().toString());
        preview.addProperty("mcp_preview_only", true);
        return preview;
    }

    private static Object schemaCatalog() {
        return QuestAuthoringExportDumper.schemaPreview();
    }

    private static String required(JsonObject args, String key) {
        if (!args.has(key) || args.get(key).isJsonNull() || args.get(key).getAsString().isBlank())
            throw new McpServer.ToolError("missing required argument: " + key);
        return args.get(key).getAsString();
    }

    private static int boundedInt(JsonObject args, String key, int fallback, int min, int max) {
        if (!args.has(key)) return fallback;
        int value = args.get(key).getAsInt();
        if (value < min || value > max) throw new McpServer.ToolError(key + " must be between " + min + " and " + max);
        return value;
    }
}
