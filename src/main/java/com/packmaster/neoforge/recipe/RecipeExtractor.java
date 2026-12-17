package com.packmaster.neoforge.recipe;

import net.minecraft.core.HolderLookup;
import net.minecraft.world.item.crafting.Recipe;

/**
 * Reads a mod's recipe class directly, for data the vanilla {@code getIngredients()} /
 * {@code getResultItem()} pair cannot express: fluids, chance outputs, extra outputs,
 * multi-step recipes and machine requirements.
 */
public interface RecipeExtractor {
    /**
     * Fills {@code out} and returns true when this extractor handles the recipe; returns
     * false, leaving {@code out} untouched, to fall through to generic extraction.
     */
    boolean extract(Recipe<?> recipe, HolderLookup.Provider registries, RecipeExtraction out);
}
