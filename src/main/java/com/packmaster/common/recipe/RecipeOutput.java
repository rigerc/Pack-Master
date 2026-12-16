package com.packmaster.common.recipe;

import java.util.Objects;

/** An item stack produced by a recipe. */
public record RecipeOutput(String itemId, int count) {
    public RecipeOutput {
        Objects.requireNonNull(itemId, "itemId");
        if (itemId.isBlank()) throw new IllegalArgumentException("itemId cannot be blank");
        if (count < 1) throw new IllegalArgumentException("Output count must be positive");
    }
}
