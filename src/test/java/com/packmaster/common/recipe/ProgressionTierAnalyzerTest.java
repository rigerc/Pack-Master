package com.packmaster.common.recipe;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class ProgressionTierAnalyzerTest {
    @Test
    void derivesTiersFromConfiguredFoundations() {
        RecipeDefinition smelt = new RecipeDefinition("test:smelt_ore", "minecraft:smelting", "test",
                List.of(new RecipeIngredientGroup(List.of("test:ore"), 1, null, null)),
                List.of(new RecipeOutput("test:ingot", 1)), List.of(), List.of(), "runtime",
                RecipeDefinition.Completeness.COMPLETE);
        RecipeDefinition craft = new RecipeDefinition("test:craft_gear", "minecraft:crafting", "test",
                List.of(
                        new RecipeIngredientGroup(List.of("test:ingot"), 4, null, null),
                        new RecipeIngredientGroup(List.of("test:rod"), 1, null, null)),
                List.of(new RecipeOutput("test:gear", 1)), List.of(), List.of(), "runtime",
                RecipeDefinition.Completeness.COMPLETE);

        var analysis = ProgressionTierAnalyzer.analyze(
                RecipeGraphBuilder.build(List.of(smelt, craft)),
                Set.of("test:ore", "test:rod"), Map.of(), null);

        assertEquals(1, analysis.assignments().get("test:ingot").tier());
        assertEquals(2, analysis.assignments().get("test:gear").tier());
        assertEquals("derived", analysis.assignments().get("test:gear").source());
        assertTrue(analysis.unclassifiedItems().isEmpty());
    }

    @Test
    void chanceOutputsAndFluidInputsAreTracked() {
        RecipeDefinition wash = new RecipeDefinition("test:wash_gravel", "create:splashing", "test",
                List.of(new RecipeIngredientGroup(List.of("minecraft:gravel"), 1, null, null)),
                List.of(new RecipeOutput("minecraft:flint", 1, 0.25)),
                List.of("create:encased_fan"), List.of(), "runtime", RecipeDefinition.Completeness.COMPLETE);
        RecipeDefinition fill = new RecipeDefinition("test:fill", "create:filling", "test",
                List.of(new RecipeIngredientGroup(List.of("minecraft:bread"), 1, null, null),
                        new RecipeIngredientGroup(List.of(RecipeNodeIds.fluid("create:honey")), 250, null, null)),
                List.of(new RecipeOutput("create:sweet_roll", 1)),
                List.of(), List.of(), "runtime", RecipeDefinition.Completeness.COMPLETE);
        RecipeGraph graph = RecipeGraphBuilder.build(List.of(wash, fill));

        var analysis = ProgressionTierAnalyzer.analyze(graph,
                Set.of("minecraft:gravel", "create:encased_fan", "minecraft:bread"), Map.of(), null);

        var flint = analysis.assignments().get("minecraft:flint");
        assertEquals("medium", flint.confidence());
        assertTrue(flint.warnings().stream().anyMatch(w -> w.contains("25.0%")));
        // The honey is required but unseeded, so the sweet roll stays unclassified.
        assertNull(analysis.assignments().get("create:sweet_roll"));
        assertTrue(analysis.unclassifiedItems().contains("fluid:create:honey"));
    }

    @Test
    void declaredTierOverridesDerivedTier() {
        RecipeDefinition recipe = new RecipeDefinition("test:make_item", "test:type", "test",
                List.of(new RecipeIngredientGroup(List.of("test:base"), 1, null, null)),
                List.of(new RecipeOutput("test:item", 1)), List.of(), List.of(), "runtime",
                RecipeDefinition.Completeness.COMPLETE);

        var analysis = ProgressionTierAnalyzer.analyze(
                RecipeGraphBuilder.build(List.of(recipe)), Set.of("test:base"),
                Map.of("test:item", 4), null);

        assertEquals(4, analysis.assignments().get("test:item").tier());
        assertEquals("declared", analysis.assignments().get("test:item").source());
    }

    @Test
    void leavesItemsWithoutKnownAcquisitionRouteUnclassified() {
        RecipeDefinition cycle = new RecipeDefinition("test:cycle", "test:type", "test",
                List.of(new RecipeIngredientGroup(List.of("test:b"), 1, null, null)),
                List.of(new RecipeOutput("test:a", 1)), List.of(), List.of(), "runtime",
                RecipeDefinition.Completeness.COMPLETE);
        RecipeGraph graph = RecipeGraphBuilder.build(List.of(cycle));
        var analysis = ProgressionTierAnalyzer.analyze(graph, Set.of(), Map.of(), null);

        assertTrue(analysis.assignments().isEmpty());
        assertTrue(analysis.unclassifiedItems().containsAll(Set.of("test:a", "test:b")));
    }

    @Test
    void rejectsOutOfRangeDeclaredTiers() {
        RecipeGraph graph = RecipeGraphBuilder.build(List.of());
        assertThrows(IllegalArgumentException.class,
                () -> ProgressionTierAnalyzer.analyze(graph, Set.of(), Map.of("test:item", 9), null));
    }
}
