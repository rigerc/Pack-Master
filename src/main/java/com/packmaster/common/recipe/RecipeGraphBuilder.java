package com.packmaster.common.recipe;

import java.util.*;

/** Builds deterministic immutable recipe indexes from normalized recipe snapshots. */
public final class RecipeGraphBuilder {
    private RecipeGraphBuilder() {}

    public static RecipeGraph build(Collection<RecipeDefinition> definitions) {
        Objects.requireNonNull(definitions, "definitions");
        Map<String, RecipeDefinition> byId = new TreeMap<>();
        Map<String, List<RecipeDefinition>> byOutput = new TreeMap<>();
        Map<String, List<RecipeDefinition>> byInput = new TreeMap<>();
        Set<String> itemIds = new TreeSet<>();

        for (RecipeDefinition recipe : definitions) {
            Objects.requireNonNull(recipe, "recipe");
            RecipeDefinition previous = byId.putIfAbsent(recipe.recipeId(), recipe);
            if (previous != null) {
                throw new IllegalArgumentException("Duplicate recipe ID: " + recipe.recipeId());
            }
            // A recipe is indexed once per item, however many slots or outputs name it.
            Set<String> outputIds = new TreeSet<>();
            for (RecipeOutput output : recipe.outputs()) outputIds.add(output.itemId());
            for (String itemId : outputIds) {
                itemIds.add(itemId);
                byOutput.computeIfAbsent(itemId, ignored -> new ArrayList<>()).add(recipe);
            }
            Set<String> inputIds = new TreeSet<>();
            for (RecipeIngredientGroup group : recipe.inputs()) inputIds.addAll(group.alternatives());
            for (String itemId : inputIds) {
                itemIds.add(itemId);
                byInput.computeIfAbsent(itemId, ignored -> new ArrayList<>()).add(recipe);
            }
            itemIds.addAll(recipe.stationIds());
        }
        Comparator<RecipeDefinition> order = Comparator.comparing(RecipeDefinition::recipeId);
        byOutput.values().forEach(list -> list.sort(order));
        byInput.values().forEach(list -> list.sort(order));
        return new RecipeGraph(byId, byOutput, byInput, itemIds);
    }
}
