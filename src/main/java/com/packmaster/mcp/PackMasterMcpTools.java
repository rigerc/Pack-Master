package com.packmaster.mcp;

import com.packmaster.common.progress.ProgressJob;
import com.packmaster.common.progress.ProgressRegistry;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.packmaster.common.config.PackMasterConfig;
import com.packmaster.forge.dumper.recipe.QuestAuthoringExportDumper;
import com.packmaster.common.dump.DatasetRegistry;
import com.packmaster.common.recipe.ProgressionTierAnalyzer;
import com.packmaster.common.recipe.RecipeDefinition;
import com.packmaster.common.recipe.RecipeGraph;
import com.packmaster.common.recipe.RecipeGraphQueryService;
import com.packmaster.common.recipe.RecipeQueryJson;
import com.packmaster.common.recipe.RecipeRouteCalculator;
import com.packmaster.neoforge.recipe.RecipeGraphRuntimeAdapter;
import dev.watdafawx.mcmcp.GameThread;
import dev.watdafawx.mcmcp.mcp.J;
import dev.watdafawx.mcmcp.mcp.McpServer;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.tags.TagKey;
import net.minecraft.world.item.Item;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Supplier;

/**
 * Read-only Pack Master tools, resources, and prompts registered on MC-MCP's existing transport.
 * This class deliberately has no file-writing or command-execution capability.
 */
public final class PackMasterMcpTools {
    private static final String SCHEMA_URI = "packmaster://quest-authoring/schema";

    private static final String ITEM_ARG = "Item resource location, e.g. minecraft:iron_ingot, or fluid:<id> for a fluid, "
            + "e.g. fluid:minecraft:water, or #<tag> for an item tag, e.g. #c:ingots/iron.";
    private static final int LIST_CAP = 50;

    /** Item tags whose members are treated as gathered base materials by route queries. */
    private static final List<String> GATHERABLE_ITEM_TAGS = List.of(
            "minecraft:logs", "minecraft:sand", "minecraft:dirt", "minecraft:flowers", "minecraft:saplings",
            "minecraft:leaves", "c:ores", "c:raw_materials", "c:cobblestones", "c:stones", "c:gravels",
            "c:sands", "c:crops", "c:seeds", "c:netherracks", "c:obsidians", "c:end_stones");
    private static final List<String> GATHERABLE_FLUIDS = List.of("fluid:minecraft:water", "fluid:minecraft:lava");

    private record Snapshot(RecipeGraph graph, ProgressionTierAnalyzer.Analysis tiers,
                            RecipeGraphQueryService queries, Map<String, String> baseReasons) {
        Set<String> baseItems() { return baseReasons.keySet(); }

        /** "item (reason)" for each declared base item the route actually stopped at. */
        List<String> declaredBaseUsed(RecipeRouteCalculator.Route route) {
            Set<String> used = new TreeSet<>(route.baseMaterials().keySet());
            used.addAll(route.machineBaseMaterials().keySet());
            List<String> out = new ArrayList<>();
            for (String item : used) {
                String why = baseReasons.get(item);
                if (why != null) out.add(item + " (" + why + ")");
            }
            return out;
        }
    }

    private PackMasterMcpTools() {}

    public static void register(McpServer mcp, Supplier<MinecraftServer> serverSupplier) {
        mcp.add(new McpServer.Tool("pm_status",
                "Read-only Pack Master status, dataset availability, live recipe graph counts, "
                        + "and the progress of any running dump or audit (active_jobs) plus the last finished ones (last_jobs).",
                J.Schema.of().build(), true, a -> {
                    MinecraftServer server = serverSupplier.get();
                    Map<String, Object> result = new HashMap<>();
                    result.put("mod", "Pack Master");
                    result.put("minecraft", "1.21.1");
                    result.put("server_available", server != null);
                    result.put("datasets", DatasetRegistry.getDatasetIds().stream().sorted().toList());
                    // Running and last finished dumps/audits: check before reading packmaster_dumps/,
                    // since a running dump's newest run folder is still incomplete.
                    result.put("active_jobs", ProgressRegistry.GLOBAL.active().stream()
                            .filter(ProgressJob::isRunning).map(ProgressJob::toMap).toList());
                    result.put("last_jobs", ProgressRegistry.GLOBAL.lastFinished().stream()
                            .map(ProgressJob::toMap).toList());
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
                "Summarize the live recipe graph, progression analysis, and cycle diagnostics. "
                        + "Long lists are capped at 50 entries with a total count.",
                J.Schema.of().build(), true, a -> graphSummary(snapshot(serverSupplier))));

        mcp.add(new McpServer.Tool("pm_recipe_producers",
                "List recipes that make an item, in the same JSON shape as the recipe_graph dump. "
                        + "Chance byproducts (not the first output and under 0.5 per craft) are listed separately "
                        + "unless include_byproducts is true. Accepts #tag for every member of an item tag.",
                J.Schema.of().str("item", ITEM_ARG)
                        .bool("include_byproducts", "also return recipes that yield the item only as a small-chance extra (default false)")
                        .required("item").build(), true, a -> {
                    Snapshot s = snapshot(serverSupplier);
                    Target t = target(serverSupplier, required(a, "item"));
                    boolean withByproducts = a.has("include_byproducts") && a.get("include_byproducts").getAsBoolean();
                    Set<RecipeDefinition> primary = new LinkedHashSet<>();
                    Set<RecipeDefinition> byproduct = new LinkedHashSet<>();
                    for (String member : t.members()) {
                        primary.addAll(s.queries().primaryProducers(member));
                        byproduct.addAll(s.queries().byproductProducers(member));
                    }
                    byproduct.removeAll(primary);
                    JsonObject out = t.describe();
                    out.add("recipes", RecipeQueryJson.recipes(primary));
                    if (withByproducts) out.add("byproduct_recipes", RecipeQueryJson.recipes(byproduct));
                    else out.add("byproduct_of", RecipeQueryJson.recipeIds(byproduct));
                    return out;
                }));

        mcp.add(new McpServer.Tool("pm_recipe_consumers",
                "List recipes that use an item as an ingredient alternative, in the same JSON shape as the "
                        + "recipe_graph dump. For #tag: recipes whose ingredient is that tag, then recipes using any member.",
                J.Schema.of().str("item", ITEM_ARG)
                        .integer("limit", "maximum recipes returned, default 200")
                        .required("item").build(), true, a -> {
                    Snapshot s = snapshot(serverSupplier);
                    Target t = target(serverSupplier, required(a, "item"));
                    List<RecipeDefinition> recipes;
                    if (t.tag() != null) {
                        recipes = s.queries().tagConsumers(t.tag(), t.members());
                    } else {
                        recipes = s.queries().consumers(t.members().get(0));
                    }
                    int limit = boundedInt(a, "limit", 200, 1, 5000);
                    JsonObject out = t.describe();
                    out.addProperty("count", recipes.size());
                    out.add("recipes", RecipeQueryJson.recipes(recipes.subList(0, Math.min(limit, recipes.size()))));
                    out.addProperty("truncated", recipes.size() > limit);
                    return out;
                }));

        mcp.add(new McpServer.Tool("pm_recipe_dependencies",
                "Items reachable upstream (ingredients of ingredients) or downstream (products of products), "
                        + "with recipe hops from the start item in depths. Reachability only: not an ingredient list; "
                        + "use pm_cheapest_route for what to actually make.",
                J.Schema.of().str("item", "Starting item resource location, or fluid:<id>")
                        .str("direction", "upstream or downstream")
                        .integer("max_depth", "Traversal depth, 1..8")
                        .integer("max_nodes", "Maximum visited item nodes, 1..500")
                        .required("item", "direction").build(), true, a -> {
                    Snapshot s = snapshot(serverSupplier);
                    String item = required(a, "item");
                    String direction = a.has("direction") ? a.get("direction").getAsString() : "upstream";
                    int depth = boundedInt(a, "max_depth", 4, 1, 8);
                    int nodes = boundedInt(a, "max_nodes", 100, 1, 500);
                    Map<String, Integer> result = switch (direction) {
                        case "upstream" -> s.queries().upstreamDepths(item, depth, nodes);
                        case "downstream" -> s.queries().downstreamDepths(item, depth, nodes);
                        default -> throw new McpServer.ToolError("direction must be upstream or downstream");
                    };
                    JsonObject out = new JsonObject();
                    out.addProperty("item", item);
                    out.addProperty("direction", direction);
                    out.addProperty("max_depth", depth);
                    out.addProperty("max_nodes", nodes);
                    out.add("items", RecipeQueryJson.strings(result.keySet()));
                    out.add("depths", RecipeQueryJson.depths(result));
                    out.addProperty("truncated", result.size() >= nodes);
                    return out;
                }));

        mcp.add(new McpServer.Tool("pm_cheapest_route",
                "The cheapest way to make an amount of an item: one recipe per step (cheapest first, vanilla preferred "
                        + "on ties), the alternative used for each ingredient group, crafts needed, base-material totals, "
                        + "and every machine (station) the route needs, expanded once each. Cost ~ processing steps; "
                        + "machines count as requirements. Base materials: items no recipe makes, pack-configured "
                        + "foundational items, members of common gatherable tags, and base_items. Use this instead of "
                        + "pm_production_chains to plan a questline.",
                J.Schema.of().str("item", ITEM_ARG + " For a tag, the cheapest member is routed.")
                        .integer("amount", "how many (mB for fluids), default 1")
                        .str("base_items", "comma-separated extra items to treat as gathered, e.g. create:zinc_ingot")
                        .integer("max_nodes", "maximum tree nodes, 1..2000, default 400")
                        .required("item").build(), true, a -> {
                    Set<String> extra = csv(a, "base_items");
                    Snapshot s = extra.isEmpty() ? snapshot(serverSupplier) : snapshot(serverSupplier, extra);
                    Target t = target(serverSupplier, required(a, "item"));
                    long amount = boundedInt(a, "amount", 1, 1, 1_000_000);
                    int nodes = boundedInt(a, "max_nodes", 400, 1, 2000);
                    var route = s.queries().cheapestRoute(t.members(), amount, nodes)
                            .orElseThrow(() -> new McpServer.ToolError("no member of " + t.input() + " has a known route"));
                    JsonObject out = RecipeQueryJson.route(route, s.declaredBaseUsed(route));
                    if (t.tag() != null) out.addProperty("tag", "#" + t.tag());
                    out.addProperty("depth", s.queries().routes().depth(route.itemId()));
                    return out;
                }));

        mcp.add(new McpServer.Tool("pm_production_chains",
                "Production trees for an item, branching over recipes and ingredient alternatives, cheapest first. "
                        + "Capped by max_recipes per item and max_alternatives per ingredient group; omitted_* counts "
                        + "say what was left out. Chance-byproduct recipes are skipped. For a single plan use pm_cheapest_route.",
                J.Schema.of().str("item", "Target item resource location, or fluid:<id>")
                        .integer("max_depth", "Maximum recipe depth, 0..8, default 3")
                        .integer("max_nodes", "Maximum chain nodes, 1..500, default 100")
                        .integer("max_recipes", "recipes expanded per item, 1..20, default " + RecipeGraphQueryService.DEFAULT_MAX_RECIPES)
                        .integer("max_alternatives", "alternatives expanded per ingredient group, 1..20, default "
                                + RecipeGraphQueryService.DEFAULT_MAX_ALTERNATIVES)
                        .required("item").build(), true, a -> {
                    Snapshot s = snapshot(serverSupplier);
                    String item = required(a, "item");
                    JsonObject out = RecipeQueryJson.chains(s.queries().productionChains(item,
                            boundedInt(a, "max_depth", 3, 0, 8),
                            boundedInt(a, "max_nodes", 100, 1, 500),
                            boundedInt(a, "max_recipes", RecipeGraphQueryService.DEFAULT_MAX_RECIPES, 1, 20),
                            boundedInt(a, "max_alternatives", RecipeGraphQueryService.DEFAULT_MAX_ALTERNATIVES, 1, 20)));
                    out.addProperty("item", item);
                    return out;
                }));

        mcp.add(new McpServer.Tool("pm_progression_tier",
                "The declared or inferred progression tier of an item, with evidence, confidence and warnings. "
                        + "When the pack configures no tiers, falls back to the cheapest route's step depth and cost "
                        + "(source route-cost, confidence low).",
                J.Schema.of().str("item", "Item resource location").required("item").build(), true, a -> {
                    Snapshot s = snapshot(serverSupplier);
                    String item = required(a, "item");
                    var tier = s.queries().progressionTier(item);
                    if (tier.isPresent()) return tier.get();
                    var routes = s.queries().routes();
                    JsonObject out = new JsonObject();
                    out.addProperty("item", item);
                    out.addProperty("classified", false);
                    out.addProperty("reason", s.tiers().assignments().isEmpty()
                            ? "The pack declares no foundational items or tiers ([progression] in packmaster.toml)."
                            : "No route from a declared foundational item.");
                    var cost = routes.cost(item);
                    if (cost.isPresent()) {
                        JsonObject fallback = new JsonObject();
                        fallback.addProperty("source", "route-cost");
                        fallback.addProperty("confidence", "low");
                        fallback.addProperty("depth", routes.depth(item));
                        fallback.add("cost", RecipeQueryJson.number(cost.get().cost()));
                        fallback.addProperty("route_source", cost.get().source().name().toLowerCase(java.util.Locale.ROOT));
                        if (cost.get().recipeId() != null) fallback.addProperty("recipe", cost.get().recipeId());
                        fallback.addProperty("note", "depth = longest chain of recipe steps (machines included) "
                                + "from base materials in the cheapest route; compare items by it, not as a tier");
                        out.add("route_estimate", fallback);
                    }
                    return out;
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
                "Tier assignments with evidence, confidence, warnings; unclassified items and cycles capped at 50.",
                "application/json", a -> progression(snapshot(serverSupplier))));
        mcp.addResource(new McpServer.Resource(SCHEMA_URI, "Quest authoring schema",
                "Target-agnostic quest JSON Schema plus objective and reward type catalogs.", "application/json",
                a -> schemaCatalog()));

        mcp.addPrompt(new McpServer.Prompt("pm_analyze_progression",
                "Analyze the recipe and progression evidence for an item using Pack Master's read-only graph tools.",
                List.of(new McpServer.PromptArgument("item", "Target item resource location", true)),
                a -> "Analyze progression for " + required(a, "item")
                        + ". Use pm_cheapest_route for the cheapest route and the machines it needs, then pm_recipe_producers, pm_recipe_consumers, pm_recipe_dependencies, pm_production_chains, and pm_progression_tier for alternatives. Preserve AND/OR ingredient semantics, distinguish unknown data from absent dependencies, and cite tool evidence."));
        mcp.addPrompt(new McpServer.Prompt("pm_design_questline",
                "Draft a target-agnostic questline grounded in the live recipe graph and progression evidence.",
                List.of(new McpServer.PromptArgument("goal", "Desired questline outcome or target item", true),
                        new McpServer.PromptArgument("starting_item", "Optional starting item or acquisition point", false)),
                a -> "Design a target-agnostic questline for goal: " + required(a, "goal")
                        + (a.has("starting_item") ? "; starting point: " + a.get("starting_item").getAsString() : "")
                        + ". First inspect pm_quest_authoring_preview, then order milestones with pm_cheapest_route (machines first: a recipe's stations must exist before it can run). Use only supported objective types (acquire, produce, consume, visit, defeat, complete, custom) and reward types (item, experience, command, unlock_recipe, custom). Mark assumptions, preserve alternative ingredient routes, and do not claim a quest was installed or written."));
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
        JsonObject out = new JsonObject();
        out.addProperty("recipe_count", s.graph().recipesById().size());
        out.addProperty("item_count", s.graph().itemIds().size());
        out.addProperty("producer_index_items", s.graph().itemIds().stream()
                .filter(id -> !s.graph().recipesProducing(id).isEmpty()).count());
        out.addProperty("consumer_index_items", s.graph().itemIds().stream()
                .filter(id -> !s.graph().recipesUsing(id).isEmpty()).count());
        out.addProperty("progression_assignments", s.tiers().assignments().size());
        out.add("unclassified_items", RecipeQueryJson.capped(s.tiers().unclassifiedItems(), LIST_CAP));
        out.add("cycles", RecipeQueryJson.capped(s.tiers().cycles(), LIST_CAP));
        out.addProperty("base_items", s.baseItems().size());
        return out;
    }

    private static Object progression(Snapshot s) {
        JsonObject out = new JsonObject();
        out.add("assignments", McpServer.GSON.toJsonTree(s.tiers().assignments().values()));
        out.add("unclassified_items", RecipeQueryJson.capped(s.tiers().unclassifiedItems(), LIST_CAP));
        out.add("cycles", RecipeQueryJson.capped(s.tiers().cycles(), LIST_CAP));
        return out;
    }

    private static Snapshot snapshot(Supplier<MinecraftServer> supplier) {
        return snapshot(supplier, Set.of());
    }

    private static Snapshot snapshot(Supplier<MinecraftServer> supplier, Set<String> extraBase) {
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

        Map<String, String> baseReasons = new TreeMap<>();
        Map<String, List<String>> gatherable = GameThread.call(server, () -> {
            Map<String, List<String>> members = new LinkedHashMap<>();
            for (String tag : GATHERABLE_ITEM_TAGS) members.put(tag, itemTagMembers(tag));
            return members;
        }, 20);
        gatherable.forEach((tag, members) -> members.forEach(m -> baseReasons.putIfAbsent(m, "#" + tag)));
        for (String fluid : GATHERABLE_FLUIDS) baseReasons.putIfAbsent(fluid, "gatherable fluid");
        foundations.forEach(f -> baseReasons.put(f, "config foundational_items"));
        extraBase.forEach(f -> baseReasons.put(f, "base_items argument"));
        return new Snapshot(graph, tiers, new RecipeGraphQueryService(graph, tiers, baseReasons.keySet()), baseReasons);
    }

    /** The item or tag an "item" argument names: an id, fluid:<id>, or #tag (item tag). */
    private record Target(String input, String tag, List<String> members) {
        JsonObject describe() {
            JsonObject out = new JsonObject();
            out.addProperty("item", input);
            if (tag != null) out.add("members", RecipeQueryJson.strings(members));
            return out;
        }
    }

    private static Target target(Supplier<MinecraftServer> supplier, String input) {
        if (!input.startsWith("#")) return new Target(input, null, List.of(input));
        String tag = input.substring(1);
        MinecraftServer server = supplier.get();
        List<String> members = server == null ? List.of() : GameThread.call(server, () -> itemTagMembers(tag), 20);
        if (members.isEmpty()) throw new McpServer.ToolError("item tag " + input + " is empty or does not exist");
        return new Target(input, tag, members);
    }

    private static List<String> itemTagMembers(String tag) {
        ResourceLocation id = ResourceLocation.tryParse(tag);
        if (id == null) return List.of();
        List<String> out = new ArrayList<>();
        for (Holder<Item> holder : BuiltInRegistries.ITEM.getTagOrEmpty(TagKey.create(Registries.ITEM, id))) {
            out.add(BuiltInRegistries.ITEM.getKey(holder.value()).toString());
        }
        out.sort(String::compareTo);
        return out;
    }

    private static Set<String> csv(JsonObject args, String key) {
        if (!args.has(key) || args.get(key).isJsonNull()) return Set.of();
        Set<String> out = new TreeSet<>();
        for (String part : args.get(key).getAsString().split(",")) {
            if (!part.isBlank()) out.add(part.trim());
        }
        return out;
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
