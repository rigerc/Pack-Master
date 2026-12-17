package com.packmaster.neoforge.recipe.compat;

import com.packmaster.common.recipe.RecipeStations;
import com.packmaster.neoforge.recipe.RecipeExtraction;
import com.packmaster.neoforge.recipe.RecipeExtractor;
import com.simibubi.create.content.processing.recipe.HeatCondition;
import com.simibubi.create.content.processing.recipe.ProcessingOutput;
import com.simibubi.create.content.processing.recipe.ProcessingRecipe;
import com.simibubi.create.content.processing.sequenced.SequencedAssemblyRecipe;
import com.simibubi.create.content.processing.sequenced.SequencedRecipe;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.Recipe;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.crafting.SizedFluidIngredient;

import java.util.List;

/**
 * Create processing and sequenced assembly recipes. Only loaded when Create is installed
 * (see {@link com.packmaster.neoforge.recipe.RecipeExtractors}).
 */
public final class CreateRecipeExtractor implements RecipeExtractor {

    @Override
    public boolean extract(Recipe<?> recipe, HolderLookup.Provider registries, RecipeExtraction out) {
        if (recipe instanceof SequencedAssemblyRecipe sequenced) {
            extractSequenced(sequenced, out);
            return true;
        }
        if (recipe instanceof ProcessingRecipe<?, ?> processing) {
            extractProcessing(processing, out);
            return true;
        }
        return false;
    }

    private static void extractProcessing(ProcessingRecipe<?, ?> recipe, RecipeExtraction out) {
        for (Ingredient ingredient : recipe.getIngredients()) out.addItemIngredient(ingredient, 1);
        for (SizedFluidIngredient fluid : recipe.getFluidIngredients()) out.addFluidIngredient(fluid, 1);

        for (ProcessingOutput output : recipe.getRollableResults()) {
            try {
                out.addItemOutput(output.getStack(), output.getChance());
            } catch (RuntimeException e) {
                // An output naming an item from an absent mod.
                out.markPartial();
            }
        }
        for (FluidStack fluid : recipe.getFluidResults()) out.addFluidOutput(fluid);

        addStations(recipe, out);
    }

    /**
     * A sequenced assembly consumes its starting item once, plus every step's extra
     * ingredients once per loop. Each step's first ingredient is the transitional item
     * Create inserts, so it is skipped.
     */
    private static void extractSequenced(SequencedAssemblyRecipe recipe, RecipeExtraction out) {
        out.addItemIngredient(recipe.getIngredient(), 1);
        int loops = Math.max(1, recipe.getLoops());

        for (SequencedRecipe<?> step : recipe.getSequence()) {
            ProcessingRecipe<?, ?> stepRecipe = step.getRecipe();
            List<Ingredient> ingredients = stepRecipe.getIngredients();
            for (int i = 1; i < ingredients.size(); i++) out.addItemIngredient(ingredients.get(i), loops);
            for (SizedFluidIngredient fluid : stepRecipe.getFluidIngredients()) out.addFluidIngredient(fluid, loops);
            addStations(stepRecipe, out);
        }

        // The result pool holds weights: the main result and any scrap outputs.
        double totalWeight = 0;
        for (ProcessingOutput output : recipe.resultPool) totalWeight += Math.max(0, output.getChance());
        for (ProcessingOutput output : recipe.resultPool) {
            try {
                double chance = totalWeight > 0 ? Math.max(0, output.getChance()) / totalWeight : 1.0;
                out.addItemOutput(output.getStack(), chance);
            } catch (RuntimeException e) {
                out.markPartial();
            }
        }
    }

    private static void addStations(ProcessingRecipe<?, ?> recipe, RecipeExtraction out) {
        ResourceLocation type = BuiltInRegistries.RECIPE_TYPE.getKey(recipe.getType());
        if (type != null) RecipeStations.forType(type.toString()).forEach(out::addStation);
        HeatCondition heat = recipe.getRequiredHeat();
        if (heat != null) RecipeStations.forCreateHeat(heat.getSerializedName()).forEach(out::addStation);
    }
}
