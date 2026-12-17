package com.packmaster.common.recipe;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class RecipeGraphBuilderTest {
    @Test
    void indexesInputsOutputsAndAlternativeIngredients() {
        RecipeDefinition recipe = new RecipeDefinition(
                "test:iron_gear", "test:machine", "test",
                List.of(
                        new RecipeIngredientGroup(List.of("minecraft:iron_ingot", "test:iron_plate"), 2, "c:test:iron_inputs", "#c:test:iron_inputs"),
                        new RecipeIngredientGroup(List.of("test:rod"), 1, null, null)),
                List.of(new RecipeOutput("test:iron_gear", 1)),
                List.of("test:press"), List.of(), "test", RecipeDefinition.Completeness.COMPLETE);

        RecipeGraph graph = RecipeGraphBuilder.build(List.of(recipe));

        assertEquals(List.of("test:iron_gear"), graph.recipesProducing("test:iron_gear")
                .stream().map(RecipeDefinition::recipeId).toList());
        assertEquals(List.of("test:iron_gear"), graph.recipesUsing("minecraft:iron_ingot")
                .stream().map(RecipeDefinition::recipeId).toList());
        assertTrue(graph.itemIds().contains("test:press"));
        assertTrue(graph.recipesById().containsKey("test:iron_gear"));
    }

    @Test
    void indexesARecipeOncePerItemAcrossRepeatedSlots() {
        RecipeIngredientGroup plank = new RecipeIngredientGroup(List.of("minecraft:oak_planks"), 1, null, null);
        RecipeDefinition chest = new RecipeDefinition("minecraft:chest", "minecraft:crafting", "minecraft",
                List.of(plank, plank, plank, plank),
                List.of(new RecipeOutput("minecraft:chest", 1), new RecipeOutput("minecraft:chest", 1, 0.5)),
                List.of(), List.of(), "test", RecipeDefinition.Completeness.COMPLETE);

        RecipeGraph graph = RecipeGraphBuilder.build(List.of(chest));

        assertEquals(1, graph.recipesUsing("minecraft:oak_planks").size());
        assertEquals(1, graph.recipesProducing("minecraft:chest").size());
    }

    @Test
    void rejectsDuplicateRecipeIds() {
        RecipeDefinition recipe = new RecipeDefinition("test:r", "test:type", "test",
                List.of(), List.of(new RecipeOutput("test:item", 1)),
                List.of(), List.of(), "test", RecipeDefinition.Completeness.COMPLETE);

        assertThrows(IllegalArgumentException.class,
                () -> RecipeGraphBuilder.build(List.of(recipe, recipe)));
    }

    @Test
    void traversesUpstreamAndDownstreamWithBounds() {
        RecipeDefinition first = new RecipeDefinition("test:a", "test:type", "test",
                List.of(new RecipeIngredientGroup(List.of("test:ore"), 1, null, null)),
                List.of(new RecipeOutput("test:ingot", 1)), List.of(), List.of(), "test",
                RecipeDefinition.Completeness.COMPLETE);
        RecipeDefinition second = new RecipeDefinition("test:b", "test:type", "test",
                List.of(new RecipeIngredientGroup(List.of("test:ingot"), 1, null, null)),
                List.of(new RecipeOutput("test:gear", 1)), List.of(), List.of(), "test",
                RecipeDefinition.Completeness.COMPLETE);
        RecipeGraph graph = RecipeGraphBuilder.build(List.of(first, second));

        assertEquals(List.of("test:ingot", "test:ore"),
                graph.upstreamItems("test:gear", 4, 20).stream().sorted().toList());
        assertEquals(List.of("test:gear", "test:ingot"),
                graph.downstreamItems("test:ore", 4, 20).stream().sorted().toList());
        assertEquals(List.of(), graph.upstreamItems("test:gear", 0, 20).stream().toList());
    }

    @Test
    void detectsIngredientOutputCycles() {
        RecipeDefinition a = new RecipeDefinition("test:a", "test:type", "test",
                List.of(new RecipeIngredientGroup(List.of("test:b"), 1, null, null)),
                List.of(new RecipeOutput("test:a", 1)), List.of(), List.of(), "test",
                RecipeDefinition.Completeness.COMPLETE);
        RecipeDefinition b = new RecipeDefinition("test:b", "test:type", "test",
                List.of(new RecipeIngredientGroup(List.of("test:a"), 1, null, null)),
                List.of(new RecipeOutput("test:b", 1)), List.of(), List.of(), "test",
                RecipeDefinition.Completeness.COMPLETE);
        assertFalse(RecipeGraphBuilder.build(List.of(a, b)).findCycles(10).isEmpty());
    }
}
