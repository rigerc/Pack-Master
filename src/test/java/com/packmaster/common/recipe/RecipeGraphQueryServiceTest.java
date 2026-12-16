package com.packmaster.common.recipe;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class RecipeGraphQueryServiceTest {
    @Test
    void exposesProducerConsumerAndTierQueries() {
        RecipeDefinition recipe = new RecipeDefinition("test:smelt", "minecraft:smelting", "test",
                List.of(new RecipeIngredientGroup(List.of("test:ore"), 1, null, null)),
                List.of(new RecipeOutput("test:ingot", 1)), List.of(), List.of(), "test",
                RecipeDefinition.Completeness.COMPLETE);
        RecipeGraph graph = RecipeGraphBuilder.build(List.of(recipe));
        var tiers = ProgressionTierAnalyzer.analyze(graph, java.util.Set.of("test:ore"),
                java.util.Map.of(), ProgressionTierAnalyzer.DEFAULT_LABELS);
        RecipeGraphQueryService service = new RecipeGraphQueryService(graph, tiers);

        assertEquals(List.of("test:smelt"),
                service.producers("test:ingot").stream().map(RecipeDefinition::recipeId).toList());
        assertEquals(List.of("test:smelt"),
                service.consumers("test:ore").stream().map(RecipeDefinition::recipeId).toList());
        assertTrue(service.progressionTier("test:ingot").isPresent());
        assertTrue(service.upstream("test:ingot", 2, 10).contains("test:ore"));
    }

    @Test
    void productionChainsPreserveAndOrIngredientSemantics() {
        RecipeDefinition oreToIngot = new RecipeDefinition("test:smelt", "minecraft:smelting", "test",
                List.of(new RecipeIngredientGroup(List.of("test:ore"), 1, null, null)),
                List.of(new RecipeOutput("test:ingot", 1)), List.of(), List.of(), "test",
                RecipeDefinition.Completeness.COMPLETE);
        RecipeDefinition makeGear = new RecipeDefinition("test:gear", "test:assembly", "test",
                List.of(
                        new RecipeIngredientGroup(List.of("test:gold_ingot", "test:ingot"), 2, "c:test:metals", "#c:test:metals"),
                        new RecipeIngredientGroup(List.of("test:rod"), 1, null, null)),
                List.of(new RecipeOutput("test:gear", 1)), List.of(), List.of(), "test",
                RecipeDefinition.Completeness.COMPLETE);
        RecipeGraph graph = RecipeGraphBuilder.build(List.of(oreToIngot, makeGear));
        RecipeGraphQueryService service = new RecipeGraphQueryService(graph, null);

        var chains = service.productionChains("test:gear", 2, 20);
        assertEquals(1, chains.size());
        assertEquals(2, chains.get(0).requiredGroups().size());
        var metalGroup = chains.get(0).requiredGroups().get(0);
        assertEquals(2, metalGroup.count());
        assertEquals(List.of("test:gold_ingot", "test:ingot"), metalGroup.alternatives());
        assertEquals(1, metalGroup.producerChains().size());
        assertEquals("test:smelt", metalGroup.producerChains().get(0).recipeId());
    }

    @Test
    void validatesTraversalBounds() {
        RecipeGraphQueryService service = new RecipeGraphQueryService(RecipeGraphBuilder.build(List.of()), null);
        assertThrows(IllegalArgumentException.class, () -> service.productionChains("test:item", -1, 10));
        assertThrows(IllegalArgumentException.class, () -> service.productionChains("test:item", 2, 0));
    }
}
