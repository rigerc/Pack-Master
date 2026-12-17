package com.packmaster.neoforge.recipe;

import com.packmaster.PackMaster;
import net.neoforged.fml.ModList;

import java.util.ArrayList;
import java.util.List;

/**
 * The mod-specific extractors for the installed mods. An extractor class is only loaded
 * when its mod is present, so mods stay optional at runtime.
 */
final class RecipeExtractors {
    private static volatile List<RecipeExtractor> active;

    private RecipeExtractors() {}

    static List<RecipeExtractor> active() {
        List<RecipeExtractor> current = active;
        if (current == null) {
            current = discover();
            active = current;
        }
        return current;
    }

    private static List<RecipeExtractor> discover() {
        List<RecipeExtractor> found = new ArrayList<>();
        ModList mods = ModList.get();
        if (mods != null && mods.isLoaded("create")) {
            try {
                found.add(new com.packmaster.neoforge.recipe.compat.CreateRecipeExtractor());
            } catch (LinkageError e) {
                PackMaster.LOGGER.warn("Create is installed but its recipe API did not match; "
                        + "Create recipes fall back to generic extraction", e);
            }
        }
        return List.copyOf(found);
    }
}
