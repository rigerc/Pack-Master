package com.packmaster.common.recipe;

import java.util.*;

/**
 * Immutable recipe graph indexes. Recipe nodes preserve AND/OR ingredient semantics:
 * all ingredient groups are required, while alternatives inside one group are OR'd.
 */
public final class RecipeGraph {
    private final Map<String, RecipeDefinition> recipesById;
    private final Map<String, List<RecipeDefinition>> recipesByOutput;
    private final Map<String, List<RecipeDefinition>> recipesByInput;
    private final Set<String> itemIds;

    RecipeGraph(Map<String, RecipeDefinition> recipesById,
                Map<String, List<RecipeDefinition>> recipesByOutput,
                Map<String, List<RecipeDefinition>> recipesByInput,
                Set<String> itemIds) {
        this.recipesById = immutableMap(recipesById);
        this.recipesByOutput = immutableListMap(recipesByOutput);
        this.recipesByInput = immutableListMap(recipesByInput);
        this.itemIds = Collections.unmodifiableSet(new TreeSet<>(itemIds));
    }

    public Map<String, RecipeDefinition> recipesById() { return recipesById; }
    public Set<String> itemIds() { return itemIds; }
    public Optional<RecipeDefinition> recipe(String recipeId) {
        return Optional.ofNullable(recipesById.get(recipeId));
    }
    public List<RecipeDefinition> recipesProducing(String itemId) {
        return recipesByOutput.getOrDefault(itemId, List.of());
    }
    public List<RecipeDefinition> recipesUsing(String itemId) {
        return recipesByInput.getOrDefault(itemId, List.of());
    }

    /** Returns the bounded set of recipes and items required upstream of an item. */
    public Set<String> upstreamItems(String itemId, int maxDepth, int maxNodes) {
        return upstreamItemDepths(itemId, maxDepth, maxNodes).keySet();
    }

    /** Returns the bounded set of products reachable downstream from an item. */
    public Set<String> downstreamItems(String itemId, int maxDepth, int maxNodes) {
        return downstreamItemDepths(itemId, maxDepth, maxNodes).keySet();
    }

    /** Upstream items with the number of recipe hops from the root (1 = a direct ingredient). */
    public Map<String, Integer> upstreamItemDepths(String itemId, int maxDepth, int maxNodes) {
        return traverse(itemId, maxDepth, maxNodes, true);
    }

    /** Downstream items with the number of recipe hops from the root (1 = a direct product). */
    public Map<String, Integer> downstreamItemDepths(String itemId, int maxDepth, int maxNodes) {
        return traverse(itemId, maxDepth, maxNodes, false);
    }

    private Map<String, Integer> traverse(String root, int maxDepth, int maxNodes, boolean upstream) {
        if (maxDepth < 0 || maxNodes < 1) throw new IllegalArgumentException("Invalid traversal bounds");
        LinkedHashMap<String, Integer> visited = new LinkedHashMap<>();
        visited.put(root, 0);
        ArrayDeque<NodeDepth> queue = new ArrayDeque<>();
        queue.add(new NodeDepth(root, 0));
        while (!queue.isEmpty() && visited.size() <= maxNodes) {
            NodeDepth current = queue.removeFirst();
            if (current.depth() >= maxDepth) continue;
            List<RecipeDefinition> adjacent = upstream
                    ? recipesProducing(current.itemId()) : recipesUsing(current.itemId());
            for (RecipeDefinition recipe : adjacent) {
                List<String> nextItems = new ArrayList<>();
                if (upstream) {
                    for (RecipeIngredientGroup group : recipe.inputs()) nextItems.addAll(group.alternatives());
                } else {
                    for (RecipeOutput output : recipe.outputs()) nextItems.add(output.itemId());
                }
                nextItems.sort(String::compareTo);
                for (String next : nextItems) {
                    if (visited.size() > maxNodes) break;
                    if (visited.putIfAbsent(next, current.depth() + 1) == null) {
                        queue.addLast(new NodeDepth(next, current.depth() + 1));
                    }
                }
            }
        }
        visited.remove(root);
        return Collections.unmodifiableMap(visited);
    }

    /** Detects item-level cycles in the projected ingredient-to-output graph. */
    public List<List<String>> findCycles(int maxCycles) {
        if (maxCycles < 1) return List.of();
        TreeSet<String> allItems = new TreeSet<>(itemIds);
        Map<String, Set<String>> edges = new TreeMap<>();
        for (RecipeDefinition recipe : recipesById.values()) {
            for (RecipeIngredientGroup input : recipe.inputs()) {
                for (String ingredient : input.alternatives()) {
                    for (RecipeOutput output : recipe.outputs()) {
                        edges.computeIfAbsent(ingredient, ignored -> new TreeSet<>()).add(output.itemId());
                    }
                }
            }
        }
        List<List<String>> cycles = new ArrayList<>();
        Set<String> globallyDone = new HashSet<>();
        for (String item : allItems) {
            if (cycles.size() >= maxCycles) break;
            detectCycles(item, edges, new ArrayList<>(), new HashSet<>(), globallyDone, cycles, maxCycles);
        }
        return List.copyOf(cycles);
    }

    private static void detectCycles(String item, Map<String, Set<String>> edges,
                                     List<String> path, Set<String> onPath, Set<String> done,
                                     List<List<String>> cycles, int maxCycles) {
        if (cycles.size() >= maxCycles || done.contains(item)) return;
        if (onPath.contains(item)) {
            int start = path.indexOf(item);
            if (start >= 0) {
                List<String> cycle = new ArrayList<>(path.subList(start, path.size()));
                cycle.add(item);
                cycles.add(List.copyOf(cycle));
            }
            return;
        }
        onPath.add(item);
        path.add(item);
        for (String next : edges.getOrDefault(item, Set.of())) {
            detectCycles(next, edges, path, onPath, done, cycles, maxCycles);
            if (cycles.size() >= maxCycles) break;
        }
        path.remove(path.size() - 1);
        onPath.remove(item);
        done.add(item);
    }

    private record NodeDepth(String itemId, int depth) {}

    private static <K, V> Map<K, V> immutableMap(Map<K, V> source) {
        return Collections.unmodifiableMap(new LinkedHashMap<>(source));
    }

    private static Map<String, List<RecipeDefinition>> immutableListMap(
            Map<String, List<RecipeDefinition>> source) {
        Map<String, List<RecipeDefinition>> result = new LinkedHashMap<>();
        source.forEach((key, value) -> result.put(key, List.copyOf(value)));
        return Collections.unmodifiableMap(result);
    }
}
