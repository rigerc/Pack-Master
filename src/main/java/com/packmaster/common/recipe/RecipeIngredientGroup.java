package com.packmaster.common.recipe;

import java.util.List;
import java.util.Objects;

/**
 * One required ingredient slot/group. The alternatives are OR'd; separate groups
 * within a recipe are AND'd. A tag reference is retained even after resolution.
 */
public record RecipeIngredientGroup(
        List<String> alternatives,
        int count,
        String tagId,
        String sourceDefinition
) {
    public RecipeIngredientGroup {
        alternatives = alternatives == null ? List.of()
                : alternatives.stream().filter(Objects::nonNull).distinct().sorted().toList();
        if (count < 1) throw new IllegalArgumentException("Ingredient count must be positive");
        tagId = blankToNull(tagId);
        sourceDefinition = blankToNull(sourceDefinition);
    }

    public boolean isResolved() {
        return !alternatives.isEmpty();
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value;
    }
}
