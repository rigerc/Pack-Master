package com.packmaster.common.recipe;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class RecipeRouteCalculatorTest {
    private static RecipeIngredientGroup in(int count, String... alternatives) {
        return new RecipeIngredientGroup(List.of(alternatives), count, null, null);
    }

    private static RecipeIngredientGroup tagged(int count, String tag, String... alternatives) {
        return new RecipeIngredientGroup(List.of(alternatives), count, tag, "#" + tag);
    }

    private static RecipeDefinition recipe(String id, String type, List<RecipeIngredientGroup> inputs,
                                           List<RecipeOutput> outputs, List<String> stations) {
        return new RecipeDefinition(id, type, "test", inputs, outputs, stations, List.of(), "test",
                RecipeDefinition.Completeness.COMPLETE);
    }

    private static RecipeDefinition craft(String id, List<RecipeIngredientGroup> inputs, String output, int count) {
        return recipe(id, "minecraft:crafting", inputs, List.of(new RecipeOutput(output, count)), List.of());
    }

    @Test
    void separatesPrimaryProducersFromChanceByproducts() {
        RecipeDefinition crushing = recipe("test:crush", "test:crushing", List.of(in(1, "test:ore")),
                List.of(new RecipeOutput("test:dust", 1), new RecipeOutput("test:gem", 1, 0.1),
                        new RecipeOutput("test:gravel", 1, 0.75)), List.of());
        assertTrue(RecipeRouteCalculator.isPrimaryProducer(crushing, "test:dust"));
        assertFalse(RecipeRouteCalculator.isPrimaryProducer(crushing, "test:gem"));
        assertTrue(RecipeRouteCalculator.isPrimaryProducer(crushing, "test:gravel"));

        var service = new RecipeGraphQueryService(RecipeGraphBuilder.build(List.of(crushing)), null);
        assertTrue(service.primaryProducers("test:gem").isEmpty());
        assertEquals(1, service.byproductProducers("test:gem").size());
        assertEquals(1, service.producers("test:gem").size());
    }

    @Test
    void routePicksCheapestRecipeAndAlternativeAndScalesCrafts() {
        RecipeGraph graph = RecipeGraphBuilder.build(List.of(
                craft("test:planks", List.of(in(1, "test:log")), "test:planks", 4),
                craft("test:stick", List.of(in(2, "test:planks")), "test:stick", 4),
                // A deeper route to sticks that must lose.
                craft("test:stick_from_ladder", List.of(in(1, "test:ladder")), "test:stick", 1),
                craft("test:ladder", List.of(in(7, "test:stick")), "test:ladder", 3),
                craft("test:torch", List.of(in(1, "test:coal", "test:charcoal"), in(1, "test:stick")), "test:torch", 4)));
        var calc = new RecipeRouteCalculator(graph, Set.of("test:log"));

        var route = calc.route("test:torch", 8, 100);
        assertEquals("test:torch", route.tree().recipeId());
        assertEquals(2, route.tree().crafts());
        var coal = route.tree().requirements().get(0);
        assertEquals("test:charcoal", coal.chosen(), "equal-cost alternatives are chosen alphabetically");
        assertEquals(2, coal.alternativeCount());
        var stick = route.tree().requirements().get(1).node();
        assertEquals("test:stick", stick.recipeId());
        assertEquals(1, stick.crafts(), "2 sticks needed, 4 per craft");
        assertEquals(1, stick.otherRecipes());
        assertEquals(Map.of("test:charcoal", 2L, "test:log", 1L), route.baseMaterials());
        assertEquals(3, calc.depth("test:torch"));
        assertFalse(route.truncated());
    }

    @Test
    void stationsAreRequirementsAndExpandedOnce() {
        RecipeGraph graph = RecipeGraphBuilder.build(List.of(
                craft("test:press", List.of(in(3, "test:iron")), "test:press", 1),
                recipe("test:plate", "test:pressing", List.of(in(1, "test:iron")),
                        List.of(new RecipeOutput("test:plate", 1)), List.of("test:press")),
                recipe("test:double", "test:pressing", List.of(in(2, "test:plate")),
                        List.of(new RecipeOutput("test:double", 1)), List.of("test:press"))));
        var calc = new RecipeRouteCalculator(graph, Set.of("test:iron"));

        assertTrue(calc.cost("test:plate").orElseThrow().cost() > calc.cost("test:press").orElseThrow().cost(),
                "a recipe costs at least as much as its machine");
        var route = calc.route("test:double", 1, 100);
        assertEquals(1, route.machines().size());
        assertEquals("test:press", route.machines().get(0).itemId());
        assertEquals(Map.of("test:iron", 2L), route.baseMaterials());
        assertEquals(Map.of("test:iron", 3L), route.machineBaseMaterials());
    }

    @Test
    void chanceOutputsScaleCraftsAndNeverRoute() {
        RecipeGraph graph = RecipeGraphBuilder.build(List.of(
                recipe("test:assemble", "test:assembly", List.of(in(1, "test:part")),
                        List.of(new RecipeOutput("test:mechanism", 1, 0.8)), List.of()),
                recipe("test:wash", "test:washing", List.of(in(1, "test:gravel")),
                        List.of(new RecipeOutput("test:flint", 1), new RecipeOutput("test:nugget", 1, 0.1)), List.of())));
        var calc = new RecipeRouteCalculator(graph, Set.of());

        assertEquals(5, calc.route("test:mechanism", 4, 10).tree().crafts(), "4 at 80% takes 5 crafts");
        var nugget = calc.cost("test:nugget").orElseThrow();
        assertEquals(RecipeRouteCalculator.Source.NO_RECIPE, nugget.source());
        assertNull(nugget.recipeId());
    }

    @Test
    void itemsOnlyMadeThroughCyclesAreAssumedObtainable() {
        RecipeGraph graph = RecipeGraphBuilder.build(List.of(
                craft("test:block", List.of(in(9, "test:gem")), "test:block", 1),
                craft("test:unpack", List.of(in(1, "test:block")), "test:gem", 9),
                craft("test:tool", List.of(in(2, "test:gem"), in(1, "test:stick")), "test:tool", 1)));
        var calc = new RecipeRouteCalculator(graph, Set.of());

        var route = calc.route("test:tool", 1, 50);
        assertEquals("test:tool", route.tree().recipeId());
        assertTrue(route.assumedItems().contains("test:gem"));
        assertEquals(RecipeRouteCalculator.Source.ASSUMED, calc.cost("test:gem").orElseThrow().source());
    }

    @Test
    void productionChainsAreCostOrderedAndReportOmissions() {
        RecipeGraph graph = RecipeGraphBuilder.build(List.of(
                craft("test:cheap", List.of(in(1, "test:a")), "test:x", 1),
                craft("test:mid", List.of(in(1, "test:b")), "test:x", 1),
                craft("test:b", List.of(in(1, "test:a")), "test:b", 1),
                craft("test:deep", List.of(in(1, "test:c")), "test:x", 1),
                craft("test:c", List.of(in(1, "test:b")), "test:c", 1),
                craft("test:y", List.of(in(1, "test:x", "test:b", "test:c")), "test:y", 1)));
        var service = new RecipeGraphQueryService(graph, null, Set.of("test:a"));

        var result = service.productionChains("test:x", 3, 100, 2, 2);
        assertEquals(List.of("test:cheap", "test:mid"),
                result.chains().stream().map(RecipeGraphQueryService.ProductionChain::recipeId).toList());
        assertEquals(1, result.omittedRecipes());

        var y = service.productionChains("test:y", 2, 100, 1, 2).chains().get(0);
        var group = y.requiredGroups().get(0);
        assertEquals(1, group.omittedAlternatives());
        assertTrue(group.omittedRecipes() > 0, "x has three recipes but only one is expanded");
    }

    @Test
    void dependencyDepthsAndTagConsumers() {
        RecipeGraph graph = RecipeGraphBuilder.build(List.of(
                craft("test:ingot", List.of(in(1, "test:ore")), "test:ingot", 1),
                craft("test:gear", List.of(tagged(4, "c:ingots", "test:ingot", "test:other_ingot")), "test:gear", 1),
                craft("test:rod", List.of(in(1, "test:other_ingot")), "test:rod", 1)));
        var service = new RecipeGraphQueryService(graph, null);

        assertEquals(Map.of("test:ingot", 1, "test:other_ingot", 1, "test:ore", 2),
                service.upstreamDepths("test:gear", 4, 50));
        assertEquals(List.of("test:gear"),
                service.tagConsumers("c:ingots", List.of()).stream().map(RecipeDefinition::recipeId).toList());
        assertEquals(List.of("test:gear", "test:rod"), service.tagConsumers("c:ingots", List.of("test:other_ingot"))
                .stream().map(RecipeDefinition::recipeId).toList());
    }
}
