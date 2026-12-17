package com.packmaster.common.recipe;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

import java.util.Locale;

/**
 * The one JSON shape for a normalized recipe, shared by the recipe, recipe_graph and
 * quest_authoring datasets so they never drift apart.
 */
public final class RecipeDefinitionJson {
    private RecipeDefinitionJson() {}

    public static JsonObject serialize(RecipeDefinition recipe) {
        JsonObject item = new JsonObject();
        item.addProperty("id", recipe.recipeId());
        item.addProperty("type", recipe.recipeType());
        item.addProperty("namespace", recipe.namespace());
        item.addProperty("source", recipe.source());
        item.addProperty("completeness", recipe.completeness().name().toLowerCase(Locale.ROOT));
        item.add("inputs", inputs(recipe));
        item.add("outputs", outputs(recipe));

        JsonArray stations = new JsonArray();
        recipe.stationIds().forEach(stations::add);
        item.add("stations", stations);
        JsonArray unlocks = new JsonArray();
        recipe.unlockIds().forEach(unlocks::add);
        item.add("unlocks", unlocks);
        return item;
    }

    private static JsonArray inputs(RecipeDefinition recipe) {
        JsonArray inputs = new JsonArray();
        for (RecipeIngredientGroup group : recipe.inputs()) {
            JsonObject input = new JsonObject();
            input.addProperty("kind", groupKind(group));
            input.addProperty("count", group.count());
            if (group.tagId() != null) input.addProperty("tag", group.tagId());
            if (group.sourceDefinition() != null) input.addProperty("source_definition", group.sourceDefinition());
            JsonArray alternatives = new JsonArray();
            group.alternatives().forEach(alternatives::add);
            input.add("alternatives", alternatives);
            inputs.add(input);
        }
        return inputs;
    }

    private static JsonArray outputs(RecipeDefinition recipe) {
        JsonArray outputs = new JsonArray();
        for (RecipeOutput output : recipe.outputs()) {
            JsonObject result = new JsonObject();
            result.addProperty("kind", RecipeNodeIds.kind(output.itemId()));
            result.addProperty("item", output.itemId());
            result.addProperty("count", output.count());
            result.addProperty("chance", output.chance());
            outputs.add(result);
        }
        return outputs;
    }

    /** "fluid" when every alternative is a fluid node; "item" otherwise (including unresolved groups). */
    private static String groupKind(RecipeIngredientGroup group) {
        if (group.alternatives().isEmpty()) {
            return group.tagId() != null && RecipeNodeIds.isFluid(group.tagId()) ? "fluid" : "item";
        }
        return group.alternatives().stream().allMatch(RecipeNodeIds::isFluid) ? "fluid" : "item";
    }
}
