package com.packmaster.common.recipe;

import java.util.*;

/**
 * Conservative, explainable tier inference over a recipe graph.
 *
 * Only explicitly supplied foundational items seed the analysis. Items with no known
 * route from a seed remain unclassified rather than being incorrectly called endgame.
 */
public final class ProgressionTierAnalyzer {
    public static final List<String> DEFAULT_LABELS =
            List.of("Foundational", "Basic", "Intermediate", "Advanced", "Endgame");

    public record TierAssignment(
            String itemId,
            int tier,
            String label,
            int minimumRecipeDepth,
            String source,
            String confidence,
            List<String> evidence,
            List<String> warnings
    ) {
        public TierAssignment {
            evidence = List.copyOf(evidence);
            warnings = List.copyOf(warnings);
        }
    }

    public record Analysis(
            Map<String, TierAssignment> assignments,
            Set<String> unclassifiedItems,
            List<List<String>> cycles
    ) {
        public Analysis {
            assignments = Collections.unmodifiableMap(new TreeMap<>(assignments));
            unclassifiedItems = Collections.unmodifiableSet(new TreeSet<>(unclassifiedItems));
            cycles = List.copyOf(cycles);
        }
    }

    private ProgressionTierAnalyzer() {}

    public static Analysis analyze(RecipeGraph graph, Set<String> foundationalItems,
                                   Map<String, Integer> declaredTiers, List<String> labels) {
        Objects.requireNonNull(graph, "graph");
        Objects.requireNonNull(foundationalItems, "foundationalItems");
        Objects.requireNonNull(declaredTiers, "declaredTiers");
        List<String> tierLabels = labels == null || labels.isEmpty() ? DEFAULT_LABELS : List.copyOf(labels);
        if (tierLabels.size() < 2) throw new IllegalArgumentException("At least two tier labels are required");

        Map<String, TierAssignment> result = new TreeMap<>();
        for (String item : foundationalItems) {
            result.put(item, assignment(item, 0, 0, "declared-foundation",
                    "high", List.of("Configured as a foundational acquisition source"), List.of(), tierLabels));
        }
        for (Map.Entry<String, Integer> entry : declaredTiers.entrySet()) {
            int tier = entry.getValue();
            if (tier < 0 || tier >= tierLabels.size()) {
                throw new IllegalArgumentException("Tier out of range for " + entry.getKey() + ": " + tier);
            }
            result.put(entry.getKey(), assignment(entry.getKey(), tier, -1, "declared",
                    "high", List.of("Explicit pack-developer tier assignment",
                            "Recipe depth was not inferred for this declared tier"), List.of(), tierLabels));
        }

        // Monotone relaxation converges after at most |items| useful updates for
        // acyclic paths. The bound also prevents pathological modded cycles.
        int maxPasses = Math.max(1, graph.itemIds().size() + 1);
        for (int pass = 0; pass < maxPasses; pass++) {
            boolean changed = false;
            for (RecipeDefinition recipe : graph.recipesById().values()) {
                if (recipe.outputs().isEmpty() || recipe.inputs().isEmpty()) continue;
                int maxInputTier = 0;
                int maxInputDepth = 0;
                boolean allGroupsResolved = true;
                boolean partial = recipe.completeness() != RecipeDefinition.Completeness.COMPLETE;
                List<String> evidence = new ArrayList<>();
                List<String> warnings = new ArrayList<>();

                for (RecipeIngredientGroup group : recipe.inputs()) {
                    int bestTier = Integer.MAX_VALUE;
                    int bestDepth = Integer.MAX_VALUE;
                    boolean groupResolved = false;
                    for (String alternative : group.alternatives()) {
                        TierAssignment known = result.get(alternative);
                        if (known != null) {
                            groupResolved = true;
                            if (known.tier() < bestTier
                                    || (known.tier() == bestTier && known.minimumRecipeDepth() < bestDepth)) {
                                bestTier = known.tier();
                                bestDepth = known.minimumRecipeDepth();
                            }
                        }
                    }
                    if (!groupResolved) {
                        allGroupsResolved = false;
                        warnings.add("No known tier for ingredient group"
                                + (group.tagId() == null ? "" : " " + group.tagId()));
                    } else {
                        maxInputTier = Math.max(maxInputTier, bestTier);
                        maxInputDepth = Math.max(maxInputDepth, bestDepth);
                        if (group.alternatives().size() > 1) {
                            evidence.add("Alternative ingredient group resolved at tier " + bestTier);
                        }
                    }
                }
                if (!allGroupsResolved) continue;

                for (String station : recipe.stationIds()) {
                    TierAssignment stationTier = result.get(station);
                    if (stationTier == null) {
                        partial = true;
                        warnings.add("Station tier unknown: " + station);
                    } else {
                        maxInputTier = Math.max(maxInputTier, stationTier.tier());
                        maxInputDepth = Math.max(maxInputDepth, stationTier.minimumRecipeDepth());
                    }
                }
                int candidateTier = Math.min(tierLabels.size() - 1, maxInputTier + 1);
                int candidateDepth = maxInputDepth + 1;
                evidence.add("Derived from recipe " + recipe.recipeId());
                evidence.add("Maximum required input tier: " + maxInputTier);
                evidence.add("Minimum known recipe depth: " + candidateDepth);
                if (recipe.stationIds().isEmpty()) {
                    evidence.add("No station requirement was supplied");
                }

                for (RecipeOutput output : recipe.outputs()) {
                    // Explicit assignments and foundations are never overwritten.
                    if (declaredTiers.containsKey(output.itemId()) || foundationalItems.contains(output.itemId())) {
                        continue;
                    }
                    TierAssignment old = result.get(output.itemId());
                    if (old == null || candidateTier < old.tier()
                            || (candidateTier == old.tier() && candidateDepth < old.minimumRecipeDepth())) {
                        List<String> outputWarnings = warnings;
                        if (!output.guaranteed()) {
                            outputWarnings = new ArrayList<>(warnings);
                            outputWarnings.add("Only a chance output (" + Math.round(output.chance() * 1000) / 10.0
                                    + "%) of recipe " + recipe.recipeId());
                        }
                        result.put(output.itemId(), assignment(output.itemId(), candidateTier, candidateDepth,
                                "derived", partial || !output.guaranteed() ? "medium" : "high",
                                evidence, outputWarnings, tierLabels));
                        changed = true;
                    }
                }
            }
            if (!changed) break;
        }

        Set<String> unclassified = new TreeSet<>(graph.itemIds());
        unclassified.removeAll(result.keySet());
        return new Analysis(result, unclassified, graph.findCycles(100));
    }

    private static TierAssignment assignment(String item, int tier, int depth, String source,
                                             String confidence, List<String> evidence,
                                             List<String> warnings, List<String> labels) {
        return new TierAssignment(item, tier, labels.get(tier), depth, source, confidence, evidence, warnings);
    }
}
