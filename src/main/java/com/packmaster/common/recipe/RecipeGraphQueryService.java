package com.packmaster.common.recipe;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * Read-only query facade for MCP tools and quest-authoring consumers.
 * Results preserve recipe ingredient groups (AND) and alternatives within a group (OR).
 */
public final class RecipeGraphQueryService {
    public record IngredientDependency(
            int count,
            String tagId,
            List<String> alternatives,
            List<ProductionChain> producerChains,
            boolean cycle,
            boolean depthLimited
    ) {
        public IngredientDependency {
            alternatives = List.copyOf(alternatives);
            producerChains = List.copyOf(producerChains);
        }
    }

    public record ProductionChain(
            String targetItem,
            String recipeId,
            List<IngredientDependency> requiredGroups,
            boolean depthLimited
    ) {
        public ProductionChain {
            requiredGroups = List.copyOf(requiredGroups);
        }
    }

    private final RecipeGraph graph;
    private final ProgressionTierAnalyzer.Analysis progression;

    public RecipeGraphQueryService(RecipeGraph graph, ProgressionTierAnalyzer.Analysis progression) {
        this.graph = java.util.Objects.requireNonNull(graph, "graph");
        this.progression = progression;
    }

    public List<RecipeDefinition> producers(String itemId) {
        return graph.recipesProducing(itemId);
    }

    public List<RecipeDefinition> consumers(String itemId) {
        return graph.recipesUsing(itemId);
    }

    public Set<String> upstream(String itemId, int maxDepth, int maxNodes) {
        return graph.upstreamItems(itemId, maxDepth, maxNodes);
    }

    public Set<String> downstream(String itemId, int maxDepth, int maxNodes) {
        return graph.downstreamItems(itemId, maxDepth, maxNodes);
    }

    public Optional<ProgressionTierAnalyzer.TierAssignment> progressionTier(String itemId) {
        return progression == null
                ? Optional.empty()
                : Optional.ofNullable(progression.assignments().get(itemId));
    }

    public List<List<String>> cycles(int maxCycles) {
        return graph.findCycles(maxCycles);
    }

    /**
     * Builds bounded alternative-aware production trees. Every input group is required;
     * every item in a group's alternatives is a possible producer branch.
     */
    public List<ProductionChain> productionChains(String targetItem, int maxDepth, int maxNodes) {
        if (maxDepth < 0 || maxNodes < 1) throw new IllegalArgumentException("Invalid production-chain bounds");
        TraversalState state = new TraversalState(maxNodes);
        List<ProductionChain> result = new ArrayList<>();
        for (RecipeDefinition recipe : graph.recipesProducing(targetItem)) {
            if (state.exhausted()) break;
            result.add(buildChain(targetItem, recipe, 0, maxDepth, state, new HashSet<>()));
        }
        return List.copyOf(result);
    }

    private ProductionChain buildChain(String targetItem, RecipeDefinition recipe, int depth,
                                       int maxDepth, TraversalState state, Set<String> path) {
        if (!state.visit()) return new ProductionChain(targetItem, recipe.recipeId(), List.of(), true);
        Set<String> nextPath = new HashSet<>(path);
        nextPath.add(targetItem);

        List<IngredientDependency> groups = new ArrayList<>();
        boolean limited = false;
        for (RecipeIngredientGroup group : recipe.inputs()) {
            List<ProductionChain> branches = new ArrayList<>();
            boolean cycle = false;
            boolean depthLimited = false;

            for (String alternative : group.alternatives()) {
                if (nextPath.contains(alternative)) {
                    cycle = true;
                    continue;
                }
                if (depth >= maxDepth) {
                    depthLimited = true;
                    continue;
                }
                for (RecipeDefinition producer : graph.recipesProducing(alternative)) {
                    if (state.exhausted()) {
                        depthLimited = true;
                        break;
                    }
                    branches.add(buildChain(alternative, producer, depth + 1,
                            maxDepth, state, nextPath));
                }
            }
            limited |= depthLimited;
            groups.add(new IngredientDependency(group.count(), group.tagId(),
                    group.alternatives(), branches, cycle, depthLimited));
        }
        return new ProductionChain(targetItem, recipe.recipeId(), groups, limited);
    }

    private static final class TraversalState {
        private final int maxNodes;
        private int visited;

        private TraversalState(int maxNodes) {
            this.maxNodes = maxNodes;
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
