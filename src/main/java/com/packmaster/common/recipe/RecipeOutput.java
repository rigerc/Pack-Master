package com.packmaster.common.recipe;

import java.util.Objects;

/**
 * A stack produced by a recipe. {@code itemId} is a graph node id (see {@link RecipeNodeIds}):
 * an item id, or a {@code fluid:}-prefixed fluid id whose {@code count} is in millibuckets.
 * {@code chance} is the probability (0, 1] that the output is produced per craft.
 */
public record RecipeOutput(String itemId, int count, double chance) {
    public RecipeOutput {
        Objects.requireNonNull(itemId, "itemId");
        if (itemId.isBlank()) throw new IllegalArgumentException("itemId cannot be blank");
        if (count < 1) throw new IllegalArgumentException("Output count must be positive");
        if (!(chance > 0) || chance > 1) throw new IllegalArgumentException("Output chance must be in (0, 1]");
    }

    public RecipeOutput(String itemId, int count) {
        this(itemId, count, 1.0);
    }

    public boolean guaranteed() {
        return chance >= 1.0;
    }

    public boolean isFluid() {
        return RecipeNodeIds.isFluid(itemId);
    }
}
