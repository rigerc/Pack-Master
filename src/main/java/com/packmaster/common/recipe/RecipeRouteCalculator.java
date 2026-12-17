package com.packmaster.common.recipe;

import java.util.*;

/**
 * Cheapest production routes over a {@link RecipeGraph}.
 *
 * <p>Cost is roughly "processing steps from base materials": a recipe costs a small step
 * penalty plus the most expensive of its requirements, where every input group and every
 * station (machine) is an AND requirement and the alternatives inside a group are OR'd.
 * This is Knuth's generalization of Dijkstra to AND/OR graphs, so the result is exact for
 * that cost model and runs in near-linear time.
 *
 * <p>Base materials cost {@link #BASE_COST} (declared by the caller: foundational items,
 * gatherable tags) or {@link #NO_RECIPE_COST} (nothing makes them: gathered, looted, or
 * dropped). Items reachable only through recipe cycles (block and storage block, recolouring)
 * are assumed obtainable at {@link #CYCLE_FALLBACK_COST} so that their consumers still get a
 * route; such items are reported as {@link Source#ASSUMED}.
 *
 * <p>An item counts as made by a recipe only if it is the recipe's first output or the recipe
 * yields at least {@link #MIN_PRIMARY_YIELD} of it per craft on average. Smaller chance
 * outputs are byproducts and are never used as a route.
 */
public final class RecipeRouteCalculator {
    public static final double MIN_PRIMARY_YIELD = 0.5;
    public static final double BASE_COST = 0.0;
    /**
     * Items nothing makes and nobody declared gatherable: loot, mob drops, or gathered blocks
     * outside the base tags. Costed above a mined ore plus a smelt, so that smelting looted gear
     * (chainmail boots into nuggets) never beats mining.
     */
    public static final double NO_RECIPE_COST = 2.5;
    public static final double CYCLE_FALLBACK_COST = 4.0;

    public enum Source { BASE, NO_RECIPE, RECIPE, ASSUMED }

    public record Cost(double cost, Source source, String recipeId) {}

    /** One requirement of a chosen recipe: an input group or a station. */
    public record GroupStep(
            String kind,              // "input" or "station"
            long amount,              // total needed for all crafts (mB for fluids)
            String tagId,
            String chosen,
            int alternativeCount,
            RouteNode node            // null when the chosen item is expanded elsewhere or limits hit
    ) {}

    public record RouteNode(
            String itemId,
            long amount,
            double cost,
            Source source,
            String recipeId,
            String recipeType,
            long crafts,
            double yieldPerCraft,
            int otherRecipes,
            List<String> stations,
            List<GroupStep> requirements,
            boolean truncated,
            List<String> warnings
    ) {}

    public record Route(
            String itemId,
            long amount,
            RouteNode tree,
            Map<String, Long> baseMaterials,
            List<RouteNode> machines,
            Map<String, Long> machineBaseMaterials,
            List<String> assumedItems,
            int nodeCount,
            boolean truncated
    ) {}

    private final RecipeGraph graph;
    private final Set<String> declaredBase;
    private final Map<String, Cost> costs;
    private final Map<String, Integer> depthMemo = new HashMap<>();

    public RecipeRouteCalculator(RecipeGraph graph, Set<String> baseItems) {
        this.graph = Objects.requireNonNull(graph, "graph");
        this.declaredBase = Set.copyOf(baseItems == null ? Set.of() : baseItems);
        this.costs = Collections.unmodifiableMap(computeCosts());
    }

    // ------------------------------------------------------------------ producer rule

    /** Average amount of {@code itemId} one craft of {@code recipe} yields (count x chance). */
    public static double yieldOf(RecipeDefinition recipe, String itemId) {
        double total = 0;
        for (RecipeOutput output : recipe.outputs()) {
            if (output.itemId().equals(itemId)) total += output.count() * output.chance();
        }
        return total;
    }

    /** True if the recipe is a real way to make the item, not a chance byproduct. */
    public static boolean isPrimaryProducer(RecipeDefinition recipe, String itemId) {
        if (recipe.outputs().isEmpty()) return false;
        if (recipe.outputs().get(0).itemId().equals(itemId)) return true;
        return yieldOf(recipe, itemId) >= MIN_PRIMARY_YIELD;
    }

    public List<RecipeDefinition> primaryProducers(String itemId) {
        return graph.recipesProducing(itemId).stream().filter(r -> isPrimaryProducer(r, itemId)).toList();
    }

    public List<RecipeDefinition> byproductProducers(String itemId) {
        return graph.recipesProducing(itemId).stream().filter(r -> !isPrimaryProducer(r, itemId)).toList();
    }

    // ------------------------------------------------------------------ costs

    public Map<String, Cost> costs() { return costs; }

    public Optional<Cost> cost(String itemId) { return Optional.ofNullable(costs.get(itemId)); }

    /** Recipe cost if all its requirements are reachable, else infinity. */
    public double recipeCost(RecipeDefinition recipe) {
        double worst = 0;
        for (List<String> group : requirementGroups(recipe)) {
            double best = Double.POSITIVE_INFINITY;
            for (String alt : group) {
                Cost c = costs.get(alt);
                if (c != null) best = Math.min(best, c.cost());
            }
            worst = Math.max(worst, best);
        }
        return penalty(recipe) + worst;
    }

    /** Longest chain of recipe steps in the cheapest route, stations included; -1 if unreachable. */
    public int depth(String itemId) {
        return depth(itemId, new HashSet<>());
    }

    private int depth(String itemId, Set<String> path) {
        Integer memo = depthMemo.get(itemId);
        if (memo != null) return memo;
        Cost cost = costs.get(itemId);
        if (cost == null) return -1;
        if (cost.recipeId() == null) return 0;
        if (!path.add(itemId)) return 0;
        RecipeDefinition recipe = graph.recipe(cost.recipeId()).orElseThrow();
        int worst = 0;
        for (List<String> group : requirementGroups(recipe)) {
            String chosen = cheapest(group);
            if (chosen != null) worst = Math.max(worst, depth(chosen, path));
        }
        path.remove(itemId);
        depthMemo.put(itemId, worst + 1);
        return worst + 1;
    }

    private static double penalty(RecipeDefinition recipe) {
        int groups = 0;
        for (RecipeIngredientGroup g : recipe.inputs()) if (g.isResolved()) groups++;
        groups += recipe.stationIds().size();
        double p = 1 + 0.05 * groups;
        if (recipe.inputs().isEmpty()) p += 3;  // inputs not recorded
        if (recipe.completeness() == RecipeDefinition.Completeness.PARTIAL
                || recipe.completeness() == RecipeDefinition.Completeness.OPAQUE) p += 0.5;
        if (!recipe.recipeType().startsWith("minecraft:")) p += 0.2;
        return p;
    }

    /** Resolved input groups plus one single-member group per station. */
    private static List<List<String>> requirementGroups(RecipeDefinition recipe) {
        List<List<String>> groups = new ArrayList<>();
        for (RecipeIngredientGroup g : recipe.inputs()) if (g.isResolved()) groups.add(g.alternatives());
        for (String station : recipe.stationIds()) groups.add(List.of(station));
        return groups;
    }

    private static Set<String> flatInputs(RecipeDefinition recipe) {
        Set<String> out = new HashSet<>();
        for (RecipeIngredientGroup g : recipe.inputs()) out.addAll(g.alternatives());
        return out;
    }

    private Map<String, Cost> computeCosts() {
        Map<String, Cost> best = new HashMap<>();
        Set<String> nodes = new TreeSet<>(graph.itemIds());
        nodes.addAll(declaredBase);
        for (String item : nodes) {
            if (declaredBase.contains(item)) {
                best.put(item, new Cost(BASE_COST, Source.BASE, null));
            } else if (graph.recipesProducing(item).stream()
                    .noneMatch(r -> isPrimaryProducer(r, item) && !flatInputs(r).contains(item))) {
                best.put(item, new Cost(NO_RECIPE_COST, Source.NO_RECIPE, null));
            }
        }

        Map<String, List<int[]>> uses = new HashMap<>();   // item -> (recipe index, group index)
        List<RecipeDefinition> recipes = new ArrayList<>(graph.recipesById().values());
        int[] remaining = new int[recipes.size()];
        double[] gmax = new double[recipes.size()];
        for (int ri = 0; ri < recipes.size(); ri++) {
            RecipeDefinition r = recipes.get(ri);
            List<List<String>> groups = requirementGroups(r);
            remaining[ri] = groups.size();
            for (int gi = 0; gi < groups.size(); gi++) {
                for (String alt : new HashSet<>(groups.get(gi))) {
                    uses.computeIfAbsent(alt, k -> new ArrayList<>()).add(new int[]{ri, gi});
                }
            }
        }

        PriorityQueue<Map.Entry<String, Double>> heap =
                new PriorityQueue<>(Map.Entry.<String, Double>comparingByValue().thenComparing(Map.Entry::getKey));
        best.forEach((item, c) -> heap.add(Map.entry(item, c.cost())));
        Set<Long> doneGroups = new HashSet<>();
        Set<String> finalized = new HashSet<>();

        java.util.function.IntConsumer offer = ri -> {
            RecipeDefinition r = recipes.get(ri);
            double c = penalty(r) + gmax[ri];
            Set<String> ins = flatInputs(r);
            Set<String> outs = new TreeSet<>();
            for (RecipeOutput o : r.outputs()) outs.add(o.itemId());
            for (String out : outs) {
                if (ins.contains(out) || !isPrimaryProducer(r, out)) continue;
                Cost current = best.get(out);
                if (current == null || c < current.cost()) {
                    best.put(out, new Cost(c, Source.RECIPE, r.recipeId()));
                    heap.add(Map.entry(out, c));
                }
            }
        };
        for (int ri = 0; ri < recipes.size(); ri++) if (remaining[ri] == 0) offer.accept(ri);

        boolean fallbackDone = false;
        while (true) {
            while (!heap.isEmpty()) {
                Map.Entry<String, Double> top = heap.poll();
                String item = top.getKey();
                if (finalized.contains(item) || top.getValue() > best.get(item).cost()) continue;
                finalized.add(item);
                double c = top.getValue();
                for (int[] use : uses.getOrDefault(item, List.of())) {
                    long key = ((long) use[0] << 32) | use[1];
                    if (!doneGroups.add(key)) continue;
                    gmax[use[0]] = Math.max(gmax[use[0]], c);
                    if (--remaining[use[0]] == 0) offer.accept(use[0]);
                }
            }
            if (fallbackDone) break;
            fallbackDone = true;
            // Items that only cycle among themselves: assume they are obtainable somehow,
            // so their consumers still get routes. Reported as ASSUMED.
            for (String item : nodes) {
                if (!best.containsKey(item) && uses.containsKey(item)) {
                    best.put(item, new Cost(CYCLE_FALLBACK_COST, Source.ASSUMED, null));
                    heap.add(Map.entry(item, CYCLE_FALLBACK_COST));
                }
            }
            if (heap.isEmpty()) break;
        }
        return best;
    }

    // ------------------------------------------------------------------ routes

    /** Cheapest member of a group: lowest cost, then vanilla, then alphabetical. Null if none reachable. */
    public String cheapest(Collection<String> alternatives) {
        String best = null;
        double bestCost = Double.POSITIVE_INFINITY;
        for (String alt : new TreeSet<>(alternatives)) {
            Cost c = costs.get(alt);
            if (c == null) continue;
            boolean better = c.cost() < bestCost - 1e-9
                    || (Math.abs(c.cost() - bestCost) <= 1e-9 && best != null
                        && !best.startsWith("minecraft:") && alt.startsWith("minecraft:"));
            if (better) {
                best = alt;
                bestCost = c.cost();
            }
        }
        return best;
    }

    /**
     * The cheapest route to {@code amount} of {@code itemId}, as a tree. Each station is
     * expanded once, in {@link Route#machines()}, rather than inside every recipe that uses it.
     */
    public Route route(String itemId, long amount, int maxNodes) {
        if (amount < 1) throw new IllegalArgumentException("amount must be positive");
        if (maxNodes < 1) throw new IllegalArgumentException("maxNodes must be positive");
        Builder builder = new Builder(maxNodes);
        RouteNode tree = builder.node(itemId, amount, new HashSet<>());
        Map<String, Long> base = new TreeMap<>(builder.base);

        List<RouteNode> machines = new ArrayList<>();
        Set<String> expanded = new HashSet<>();
        builder.base.clear();
        while (true) {
            List<String> pending = builder.stations.stream()
                    .filter(s -> !expanded.contains(s))
                    .sorted(Comparator.comparingDouble((String s) -> costs.containsKey(s) ? costs.get(s).cost() : 1e9)
                            .thenComparing(s -> s))
                    .toList();
            if (pending.isEmpty()) break;
            for (String station : pending) {
                expanded.add(station);
                machines.add(builder.node(station, 1, new HashSet<>()));
            }
        }
        machines.sort(Comparator.comparingDouble(RouteNode::cost).thenComparing(RouteNode::itemId));
        return new Route(itemId, amount, tree, base, machines, new TreeMap<>(builder.base),
                List.copyOf(new TreeSet<>(builder.assumed)), builder.nodes, builder.truncated);
    }

    private final class Builder {
        final int maxNodes;
        int nodes;
        boolean truncated;
        final Map<String, Long> base = new HashMap<>();
        final Set<String> stations = new LinkedHashSet<>();
        final Set<String> assumed = new HashSet<>();

        Builder(int maxNodes) { this.maxNodes = maxNodes; }

        RouteNode node(String itemId, long amount, Set<String> path) {
            nodes++;
            Cost cost = costs.get(itemId);
            List<String> warnings = new ArrayList<>();
            if (cost == null) {
                warnings.add("no known route: nothing reachable makes this item");
                base.merge(itemId, amount, Long::sum);
                return leaf(itemId, amount, Double.POSITIVE_INFINITY, null, warnings, false);
            }
            if (cost.source() == Source.ASSUMED) {
                assumed.add(itemId);
                warnings.add("only made through recipe cycles; assumed obtainable (gathered, looted or dropped)");
            }
            if (cost.recipeId() == null) {
                base.merge(itemId, amount, Long::sum);
                return leaf(itemId, amount, cost.cost(), cost.source(), warnings, false);
            }
            if (nodes > maxNodes || path.contains(itemId)) {
                truncated = true;
                base.merge(itemId, amount, Long::sum);
                return leaf(itemId, amount, cost.cost(), cost.source(), List.of("not expanded: node limit"), true);
            }
            RecipeDefinition recipe = graph.recipe(cost.recipeId()).orElseThrow();
            double perCraft = yieldOf(recipe, itemId);
            long crafts = perCraft > 0 ? (long) Math.ceil(amount / perCraft - 1e-9) : amount;
            if (recipe.completeness() != RecipeDefinition.Completeness.COMPLETE
                    && recipe.completeness() != RecipeDefinition.Completeness.SYNTHETIC) {
                warnings.add("recipe is " + recipe.completeness().name().toLowerCase(Locale.ROOT)
                        + ": ingredients may be incomplete");
            }
            if (recipe.inputs().isEmpty()) warnings.add("recipe records no inputs");

            Set<String> nextPath = new HashSet<>(path);
            nextPath.add(itemId);
            List<GroupStep> steps = new ArrayList<>();
            for (RecipeIngredientGroup group : recipe.inputs()) {
                if (!group.isResolved()) {
                    warnings.add("unresolved ingredient" + (group.tagId() != null ? " #" + group.tagId() : ""));
                    continue;
                }
                long need = group.count() * crafts;
                String chosen = cheapest(group.alternatives());
                RouteNode child = chosen == null ? null : node(chosen, need, nextPath);
                steps.add(new GroupStep("input", need, group.tagId(), chosen, group.alternatives().size(), child));
            }
            for (String station : recipe.stationIds()) {
                stations.add(station);
                steps.add(new GroupStep("station", 1, null, station, 1, null));
            }
            int other = (int) graph.recipesProducing(itemId).stream()
                    .filter(r -> isPrimaryProducer(r, itemId) && !r.recipeId().equals(recipe.recipeId())).count();
            return new RouteNode(itemId, amount, cost.cost(), cost.source(), recipe.recipeId(), recipe.recipeType(),
                    crafts, perCraft, other, recipe.stationIds(), steps, false, warnings);
        }

        RouteNode leaf(String itemId, long amount, double cost, Source source, List<String> warnings, boolean cut) {
            int recipes = (int) graph.recipesProducing(itemId).stream().filter(r -> isPrimaryProducer(r, itemId)).count();
            return new RouteNode(itemId, amount, cost, source, null, null, 0, 0, recipes,
                    List.of(), List.of(), cut, warnings);
        }
    }
}
