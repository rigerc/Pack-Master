package com.packmaster.common.recipe;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Read-only query facade for MCP tools and quest-authoring consumers.
 * Results preserve recipe ingredient groups (AND) and alternatives within a group (OR).
 */
public final class RecipeGraphQueryService {
    public static final int DEFAULT_MAX_RECIPES = 3;
    public static final int DEFAULT_MAX_ALTERNATIVES = 2;

    public record IngredientDependency(
            int count,
            String tagId,
            List<String> alternatives,
            List<ProductionChain> producerChains,
            boolean cycle,
            boolean depthLimited,
            int omittedAlternatives,
            int omittedRecipes
    ) {
        public IngredientDependency {
            alternatives = List.copyOf(alternatives);
            producerChains = List.copyOf(producerChains);
        }
    }

    public record ProductionChain(
            String targetItem,
            String recipeId,
            double cost,
            List<String> stationIds,
            List<IngredientDependency> requiredGroups,
            boolean depthLimited
    ) {
        public ProductionChain {
            stationIds = List.copyOf(stationIds);
            requiredGroups = List.copyOf(requiredGroups);
        }
    }

    /** Top-level chains plus how many producing recipes were left out by {@code maxRecipes}. */
    public record ChainResult(List<ProductionChain> chains, int omittedRecipes, int byproductRecipes) {
        public ChainResult {
            chains = List.copyOf(chains);
        }
    }

    private final RecipeGraph graph;
    private final ProgressionTierAnalyzer.Analysis progression;
    private final Set<String> baseItems;
    private RecipeRouteCalculator routes;

    public RecipeGraphQueryService(RecipeGraph graph, ProgressionTierAnalyzer.Analysis progression) {
        this(graph, progression, Set.of());
    }

    /**
     * @param baseItems items treated as base materials (cost 0) by route and cost queries, e.g.
     *                  configured foundational items and members of gatherable tags
     */
    public RecipeGraphQueryService(RecipeGraph graph, ProgressionTierAnalyzer.Analysis progression,
                                   Set<String> baseItems) {
        this.graph = java.util.Objects.requireNonNull(graph, "graph");
        this.progression = progression;
        this.baseItems = Set.copyOf(baseItems == null ? Set.of() : baseItems);
    }

    public RecipeGraph graph() { return graph; }

    /** Lazily built: costs every item in the graph once. */
    public synchronized RecipeRouteCalculator routes() {
        if (routes == null) routes = new RecipeRouteCalculator(graph, baseItems);
        return routes;
    }

    /** Every recipe with the item among its outputs, chance byproducts included. */
    public List<RecipeDefinition> producers(String itemId) {
        return graph.recipesProducing(itemId);
    }

    /** Recipes that really make the item: first output, or at least 0.5 per craft on average. */
    public List<RecipeDefinition> primaryProducers(String itemId) {
        return graph.recipesProducing(itemId).stream()
                .filter(r -> RecipeRouteCalculator.isPrimaryProducer(r, itemId)).toList();
    }

    /** Recipes that only sometimes yield the item as a small-chance extra output. */
    public List<RecipeDefinition> byproductProducers(String itemId) {
        return graph.recipesProducing(itemId).stream()
                .filter(r -> !RecipeRouteCalculator.isPrimaryProducer(r, itemId)).toList();
    }

    public List<RecipeDefinition> consumers(String itemId) {
        return graph.recipesUsing(itemId);
    }

    /**
     * Recipes that use a tag: those with an ingredient group recorded as that tag, then those
     * using any member. {@code tagId} has no leading '#'.
     */
    public List<RecipeDefinition> tagConsumers(String tagId, Collection<String> members) {
        Set<RecipeDefinition> out = new LinkedHashSet<>();
        for (RecipeDefinition recipe : graph.recipesById().values()) {
            for (RecipeIngredientGroup group : recipe.inputs()) {
                if (tagId.equals(group.tagId())) {
                    out.add(recipe);
                    break;
                }
            }
        }
        for (String member : members) out.addAll(graph.recipesUsing(member));
        return List.copyOf(out);
    }

    public Set<String> upstream(String itemId, int maxDepth, int maxNodes) {
        return graph.upstreamItems(itemId, maxDepth, maxNodes);
    }

    public Set<String> downstream(String itemId, int maxDepth, int maxNodes) {
        return graph.downstreamItems(itemId, maxDepth, maxNodes);
    }

    public Map<String, Integer> upstreamDepths(String itemId, int maxDepth, int maxNodes) {
        return graph.upstreamItemDepths(itemId, maxDepth, maxNodes);
    }

    public Map<String, Integer> downstreamDepths(String itemId, int maxDepth, int maxNodes) {
        return graph.downstreamItemDepths(itemId, maxDepth, maxNodes);
    }

    public Optional<ProgressionTierAnalyzer.TierAssignment> progressionTier(String itemId) {
        return progression == null
                ? Optional.empty()
                : Optional.ofNullable(progression.assignments().get(itemId));
    }

    public List<List<String>> cycles(int maxCycles) {
        return graph.findCycles(maxCycles);
    }

    /** The cheapest route to {@code amount} of the cheapest of {@code candidates} (an item or a tag's members). */
    public Optional<RecipeRouteCalculator.Route> cheapestRoute(Collection<String> candidates, long amount, int maxNodes) {
        String chosen = routes().cheapest(candidates);
        if (chosen == null) {
            if (candidates.size() != 1) return Optional.empty();
            chosen = candidates.iterator().next();
        }
        return Optional.of(routes().route(chosen, amount, maxNodes));
    }

    /** Builds bounded production trees with every branch; equivalent to unlimited recipes and alternatives. */
    public List<ProductionChain> productionChains(String targetItem, int maxDepth, int maxNodes) {
        return productionChains(targetItem, maxDepth, maxNodes, Integer.MAX_VALUE, Integer.MAX_VALUE).chains();
    }

    /**
     * Builds bounded, alternative-aware production trees. Every input group is required;
     * alternatives are OR branches. Recipes and alternatives are ordered cheapest first and
     * capped at {@code maxRecipes} per item and {@code maxAlternatives} per group; chance
     * byproduct recipes are skipped. Omitted counts are reported so callers know the tree is partial.
     */
    public ChainResult productionChains(String targetItem, int maxDepth, int maxNodes,
                                        int maxRecipes, int maxAlternatives) {
        if (maxDepth < 0 || maxNodes < 1 || maxRecipes < 1 || maxAlternatives < 1) {
            throw new IllegalArgumentException("Invalid production-chain bounds");
        }
        TraversalState state = new TraversalState(maxNodes, maxRecipes, maxAlternatives);
        List<RecipeDefinition> recipes = orderedProducers(targetItem);
        List<ProductionChain> result = new ArrayList<>();
        for (RecipeDefinition recipe : recipes.subList(0, Math.min(maxRecipes, recipes.size()))) {
            if (state.exhausted()) break;
            result.add(buildChain(targetItem, recipe, 0, maxDepth, state, new HashSet<>()));
        }
        return new ChainResult(result, Math.max(0, recipes.size() - result.size()),
                byproductProducers(targetItem).size());
    }

    private List<RecipeDefinition> orderedProducers(String itemId) {
        RecipeRouteCalculator calc = routes();
        return primaryProducers(itemId).stream()
                .filter(r -> !inputsOf(r).contains(itemId))
                .sorted(Comparator.comparingDouble(calc::recipeCost).thenComparing(RecipeDefinition::recipeId))
                .toList();
    }

    private List<String> orderedAlternatives(List<String> alternatives) {
        RecipeRouteCalculator calc = routes();
        return alternatives.stream()
                .sorted(Comparator.comparingDouble((String a) -> calc.cost(a)
                                .map(RecipeRouteCalculator.Cost::cost).orElse(Double.POSITIVE_INFINITY))
                        .thenComparing((String a) -> !a.startsWith("minecraft:"))
                        .thenComparing(a -> a))
                .toList();
    }

    private static Set<String> inputsOf(RecipeDefinition recipe) {
        Set<String> out = new HashSet<>();
        for (RecipeIngredientGroup g : recipe.inputs()) out.addAll(g.alternatives());
        return out;
    }

    private ProductionChain buildChain(String targetItem, RecipeDefinition recipe, int depth,
                                       int maxDepth, TraversalState state, Set<String> path) {
        double cost = routes().recipeCost(recipe);
        if (!state.visit()) {
            return new ProductionChain(targetItem, recipe.recipeId(), cost, recipe.stationIds(), List.of(), true);
        }
        Set<String> nextPath = new HashSet<>(path);
        nextPath.add(targetItem);

        List<IngredientDependency> groups = new ArrayList<>();
        boolean limited = false;
        for (RecipeIngredientGroup group : recipe.inputs()) {
            List<ProductionChain> branches = new ArrayList<>();
            boolean cycle = false;
            boolean depthLimited = false;
            int omittedRecipes = 0;

            List<String> alternatives = orderedAlternatives(group.alternatives());
            int shown = Math.min(state.maxAlternatives, alternatives.size());
            for (String alternative : alternatives.subList(0, shown)) {
                if (nextPath.contains(alternative)) {
                    cycle = true;
                    continue;
                }
                if (depth >= maxDepth) {
                    depthLimited = true;
                    continue;
                }
                List<RecipeDefinition> producers = orderedProducers(alternative);
                int taken = 0;
                for (RecipeDefinition producer : producers) {
                    if (taken >= state.maxRecipes) break;
                    if (state.exhausted()) {
                        depthLimited = true;
                        break;
                    }
                    branches.add(buildChain(alternative, producer, depth + 1, maxDepth, state, nextPath));
                    taken++;
                }
                omittedRecipes += producers.size() - taken;
            }
            limited |= depthLimited;
            groups.add(new IngredientDependency(group.count(), group.tagId(), group.alternatives(), branches,
                    cycle, depthLimited, alternatives.size() - shown, omittedRecipes));
        }
        return new ProductionChain(targetItem, recipe.recipeId(), cost, recipe.stationIds(), groups, limited);
    }

    private static final class TraversalState {
        private final int maxNodes;
        private final int maxRecipes;
        private final int maxAlternatives;
        private int visited;

        private TraversalState(int maxNodes, int maxRecipes, int maxAlternatives) {
            this.maxNodes = maxNodes;
            this.maxRecipes = maxRecipes;
            this.maxAlternatives = maxAlternatives;
        }

        private boolean visit() {
            if (visited >= maxNodes) return false;
            visited++;
            return true;
        }

        private boolean exhausted() {
            return visited >= maxNodes;
        }
    }
}
