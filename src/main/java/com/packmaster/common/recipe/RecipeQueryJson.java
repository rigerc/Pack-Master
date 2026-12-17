package com.packmaster.common.recipe;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.util.Collection;
import java.util.Locale;
import java.util.Map;

/**
 * JSON shapes for recipe-graph query results (MCP tools). Field names are snake_case and
 * recipes use {@link RecipeDefinitionJson}, so results read like the dumped datasets.
 */
public final class RecipeQueryJson {
    private RecipeQueryJson() {}

    public static JsonArray recipes(Collection<RecipeDefinition> recipes) {
        JsonArray out = new JsonArray();
        recipes.forEach(r -> out.add(RecipeDefinitionJson.serialize(r)));
        return out;
    }

    public static JsonArray strings(Collection<String> values) {
        JsonArray out = new JsonArray();
        values.forEach(out::add);
        return out;
    }

    public static JsonArray recipeIds(Collection<RecipeDefinition> recipes) {
        JsonArray out = new JsonArray();
        recipes.forEach(r -> out.add(r.recipeId()));
        return out;
    }

    /** A list capped at {@code limit}, as {count, items, truncated}. */
    public static JsonObject capped(Collection<?> values, int limit) {
        JsonObject out = new JsonObject();
        out.addProperty("count", values.size());
        JsonArray items = new JsonArray();
        int i = 0;
        for (Object value : values) {
            if (i++ >= limit) break;
            if (value instanceof Collection<?> c) {
                JsonArray inner = new JsonArray();
                c.forEach(v -> inner.add(String.valueOf(v)));
                items.add(inner);
            } else {
                items.add(String.valueOf(value));
            }
        }
        out.add("items", items);
        out.addProperty("truncated", values.size() > limit);
        return out;
    }

    public static JsonObject chains(RecipeGraphQueryService.ChainResult result) {
        JsonObject out = new JsonObject();
        JsonArray chains = new JsonArray();
        result.chains().forEach(c -> chains.add(chain(c)));
        out.add("chains", chains);
        out.addProperty("omitted_recipes", result.omittedRecipes());
        out.addProperty("byproduct_recipes", result.byproductRecipes());
        return out;
    }

    public static JsonObject chain(RecipeGraphQueryService.ProductionChain chain) {
        JsonObject out = new JsonObject();
        out.addProperty("item", chain.targetItem());
        out.addProperty("kind", RecipeNodeIds.kind(chain.targetItem()));
        out.addProperty("recipe", chain.recipeId());
        out.add("cost", number(chain.cost()));
        out.add("stations", strings(chain.stationIds()));
        JsonArray groups = new JsonArray();
        for (RecipeGraphQueryService.IngredientDependency g : chain.requiredGroups()) {
            JsonObject group = new JsonObject();
            group.addProperty("count", g.count());
            if (g.tagId() != null) group.addProperty("tag", g.tagId());
            group.add("alternatives", strings(g.alternatives()));
            if (g.omittedAlternatives() > 0) group.addProperty("omitted_alternatives", g.omittedAlternatives());
            if (g.omittedRecipes() > 0) group.addProperty("omitted_recipes", g.omittedRecipes());
            if (g.cycle()) group.addProperty("cycle", true);
            if (g.depthLimited()) group.addProperty("depth_limited", true);
            JsonArray producers = new JsonArray();
            g.producerChains().forEach(c -> producers.add(chain(c)));
            group.add("producers", producers);
            groups.add(group);
        }
        out.add("inputs", groups);
        out.addProperty("depth_limited", chain.depthLimited());
        return out;
    }

    public static JsonObject route(RecipeRouteCalculator.Route route, Collection<String> assumedBase) {
        JsonObject out = new JsonObject();
        out.addProperty("item", route.itemId());
        out.addProperty("kind", RecipeNodeIds.kind(route.itemId()));
        out.addProperty("amount", route.amount());
        out.add("tree", node(route.tree()));
        out.add("base_materials", amounts(route.baseMaterials()));
        JsonArray machines = new JsonArray();
        route.machines().forEach(m -> machines.add(node(m)));
        out.add("machines", machines);
        out.add("machine_base_materials", amounts(route.machineBaseMaterials()));
        out.add("assumed_obtainable", strings(route.assumedItems()));
        out.addProperty("node_count", route.nodeCount());
        out.addProperty("truncated", route.truncated());
        if (assumedBase != null) out.add("declared_base_items_used", strings(assumedBase));
        return out;
    }

    public static JsonObject node(RecipeRouteCalculator.RouteNode node) {
        JsonObject out = new JsonObject();
        out.addProperty("item", node.itemId());
        out.addProperty("kind", RecipeNodeIds.kind(node.itemId()));
        out.addProperty("amount", node.amount());
        out.add("cost", number(node.cost()));
        out.addProperty("source", node.source() == null ? "none" : node.source().name().toLowerCase(Locale.ROOT));
        if (node.recipeId() != null) {
            out.addProperty("recipe", node.recipeId());
            out.addProperty("type", node.recipeType());
            out.addProperty("crafts", node.crafts());
            out.add("yield_per_craft", number(node.yieldPerCraft()));
            out.add("stations", strings(node.stations()));
            JsonArray reqs = new JsonArray();
            for (RecipeRouteCalculator.GroupStep step : node.requirements()) {
                if (!"input".equals(step.kind())) continue;
                JsonObject req = new JsonObject();
                req.addProperty("amount", step.amount());
                if (step.tagId() != null) req.addProperty("tag", step.tagId());
                if (step.alternativeCount() > 1) req.addProperty("alternatives", step.alternativeCount());
                if (step.node() != null) req.add("use", node(step.node()));
                else req.addProperty("use", step.chosen());
                reqs.add(req);
            }
            out.add("inputs", reqs);
        }
        if (node.otherRecipes() > 0) out.addProperty("other_recipes", node.otherRecipes());
        if (node.truncated()) out.addProperty("truncated", true);
        if (!node.warnings().isEmpty()) out.add("warnings", strings(node.warnings()));
        return out;
    }

    private static JsonObject amounts(Map<String, Long> amounts) {
        JsonObject out = new JsonObject();
        amounts.forEach(out::addProperty);
        return out;
    }

    /** Rounded to 2 decimals; infinity as the string "unreachable". */
    public static JsonElement number(double value) {
        if (Double.isInfinite(value) || Double.isNaN(value)) return new com.google.gson.JsonPrimitive("unreachable");
        return new com.google.gson.JsonPrimitive(Math.round(value * 100.0) / 100.0);
    }

    public static JsonObject depths(Map<String, Integer> depths) {
        JsonObject out = new JsonObject();
        depths.forEach(out::addProperty);
        return out;
    }
}
