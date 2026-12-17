package com.packmaster.neoforge.recipe;

import com.packmaster.PackMaster;
import com.packmaster.common.recipe.RecipeDefinition;
import com.packmaster.common.recipe.RecipeGraph;
import com.packmaster.common.recipe.RecipeGraphBuilder;
import com.packmaster.common.recipe.RecipeIngredientGroup;
import com.packmaster.common.recipe.RecipeStations;
import com.packmaster.common.util.ReflectionHelper;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.item.crafting.RecipeManager;
import net.minecraft.world.item.crafting.SmithingTransformRecipe;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Converts a live 1.21.1 RecipeManager snapshot to the loader-neutral recipe graph.
 *
 * Call on the logical server thread after datapacks and tags have loaded. The resulting graph is
 * immutable and safe to pass to background analysis workers.
 */
public final class RecipeGraphRuntimeAdapter {
    private static final AtomicBoolean EXTRACTOR_FAILURE_LOGGED = new AtomicBoolean();

    private RecipeGraphRuntimeAdapter() {}

    public static RecipeGraph snapshot(MinecraftServer server) {
        if (server == null) throw new IllegalArgumentException("server cannot be null");
        if (!server.isSameThread()) throw new IllegalStateException("Recipe snapshots must be taken on the server thread");

        return snapshot(server.getRecipeManager(), server.registryAccess());
    }

    /** Client-safe overload used by JEI after the server recipe sync. */
    public static RecipeGraph snapshot(RecipeManager manager, HolderLookup.Provider registries) {
        if (manager == null || registries == null) throw new IllegalArgumentException("Recipe manager and registries are required");
        List<RecipeDefinition> definitions = new ArrayList<>();
        for (RecipeHolder<?> holder : manager.getRecipes()) {
            definitions.add(convert(holder, registries));
        }
        return RecipeGraphBuilder.build(definitions);
    }

    /**
     * Normalizes one recipe: a mod-specific extractor when one handles it, otherwise the
     * generic {@code getIngredients()} / {@code getResultItem()} reading.
     */
    public static RecipeDefinition convert(RecipeHolder<?> holder, HolderLookup.Provider registries) {
        Recipe<?> recipe = holder.value();
        ResourceLocation id = holder.id();
        ResourceLocation type = BuiltInRegistries.RECIPE_TYPE.getKey(recipe.getType());
        String typeId = type == null ? "unknown:unknown" : type.toString();

        RecipeExtraction extraction = null;
        for (RecipeExtractor extractor : RecipeExtractors.active()) {
            RecipeExtraction candidate = new RecipeExtraction();
            try {
                if (extractor.extract(recipe, registries, candidate)) {
                    extraction = candidate;
                    break;
                }
            } catch (RuntimeException | LinkageError e) {
                if (EXTRACTOR_FAILURE_LOGGED.compareAndSet(false, true)) {
                    PackMaster.LOGGER.warn("Recipe extractor {} failed on {}; falling back to generic extraction "
                            + "(further failures are not logged)", extractor.getClass().getSimpleName(), id, e);
                }
            }
        }
        if (extraction == null) {
            extraction = extractGeneric(recipe, registries);
            RecipeStations.forType(typeId).forEach(extraction::addStation);
        }

        List<RecipeIngredientGroup> inputs = extraction.mergedInputs();
        boolean partial = extraction.partial() || extraction.outputs().isEmpty()
                // Something is made from nothing: the inputs are stored where we cannot see them.
                || inputs.isEmpty();
        RecipeDefinition.Completeness completeness = extraction.opaque()
                ? RecipeDefinition.Completeness.OPAQUE
                : partial ? RecipeDefinition.Completeness.PARTIAL
                : RecipeDefinition.Completeness.COMPLETE;

        return new RecipeDefinition(
                id.toString(),
                typeId,
                id.getNamespace(),
                inputs,
                extraction.outputs(),
                extraction.stations(),
                List.of(),
                id.getNamespace(),
                completeness
        );
    }

    private static RecipeExtraction extractGeneric(Recipe<?> recipe, HolderLookup.Provider registries) {
        RecipeExtraction extraction = new RecipeExtraction();
        if (recipe instanceof SmithingTransformRecipe) {
            // Vanilla smithing keeps its slots in fields and returns no getIngredients().
            for (String slot : List.of("template", "base", "addition")) {
                Ingredient ingredient = ReflectionHelper.getField(recipe, slot, Ingredient.class);
                if (ingredient == null) extraction.markPartial();
                else extraction.addItemIngredient(ingredient, 1);
            }
        } else {
            for (Ingredient ingredient : recipe.getIngredients()) {
                extraction.addItemIngredient(ingredient, 1);
            }
        }
        try {
            ItemStack result = recipe.getResultItem(registries);
            extraction.addItemOutput(result, 1.0);
        } catch (RuntimeException ignored) {
            extraction.markPartial();
        }
        return extraction;
    }
}
