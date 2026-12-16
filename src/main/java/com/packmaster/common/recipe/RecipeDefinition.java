package com.packmaster.common.recipe;

import java.util.List;
import java.util.Objects;

/**
 * Loader-neutral recipe snapshot. Minecraft/NeoForge objects must be converted to
 * this type on the appropriate game thread before graph analysis.
 */
public record RecipeDefinition(
        String recipeId,
        String recipeType,
        String namespace,
        List<RecipeIngredientGroup> inputs,
        List<RecipeOutput> outputs,
        List<String> stationIds,
        List<String> unlockIds,
        String source,
        Completeness completeness
) {
    public enum Completeness { COMPLETE, PARTIAL, OPAQUE, SYNTHETIC }

    public RecipeDefinition {
        Objects.requireNonNull(recipeId, "recipeId");
        Objects.requireNonNull(recipeType, "recipeType");
        if (recipeId.isBlank() || recipeType.isBlank()) {
            throw new IllegalArgumentException("Recipe ID and type cannot be blank");
        }
        namespace = namespace == null || namespace.isBlank()
                ? namespaceOf(recipeId) : namespace;
        inputs = inputs == null ? List.of() : List.copyOf(inputs);
        outputs = outputs == null ? List.of() : List.copyOf(outputs);
        stationIds = stationIds == null ? List.of() : stationIds.stream().distinct().sorted().toList();
        unlockIds = unlockIds == null ? List.of() : unlockIds.stream().distinct().sorted().toList();
        source = source == null || source.isBlank() ? "runtime" : source;
        completeness = completeness == null ? Completeness.COMPLETE : completeness;
    }

    private static String namespaceOf(String id) {
        int separator = id.indexOf(':');
        return separator > 0 ? id.substring(0, separator) : "unknown";
    }
}
