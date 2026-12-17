package com.packmaster.client.jei;

import com.packmaster.common.config.PackMasterConfig;
import com.packmaster.common.recipe.ProgressionTierAnalyzer;
import com.packmaster.common.recipe.RecipeDefinition;
import com.packmaster.common.recipe.RecipeGraph;
import com.packmaster.common.recipe.RecipeGraphBuilder;
import com.packmaster.common.recipe.RecipeIngredientGroup;
import com.packmaster.common.recipe.RecipeOutput;
import com.packmaster.neoforge.recipe.RecipeGraphRuntimeAdapter;
import mezz.jei.api.IModPlugin;
import mezz.jei.api.JeiPlugin;
import mezz.jei.api.registration.IRecipeCategoryRegistration;
import mezz.jei.api.registration.IRecipeRegistration;
import mezz.jei.api.runtime.IJeiRuntime;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;

/**
 * Optional JEI integration. This class is isolated in a client-only package and is
 * never referenced by common or dedicated-server entrypoints.
 */
@JeiPlugin
public final class PackMasterJeiPlugin implements IModPlugin {
    private volatile IJeiRuntime runtime;
    private volatile List<ProgressionJeiRecipe> previousRecipes = List.of();

    @Override
    public ResourceLocation getPluginUid() {
        return ResourceLocation.fromNamespaceAndPath("packmaster", "jei");
    }

    @Override
    public void registerCategories(IRecipeCategoryRegistration registration) {
        registration.addRecipeCategories(new ProgressionRecipeCategory(registration.getJeiHelpers().getGuiHelper()));
    }

    @Override
    public void registerRecipes(IRecipeRegistration registration) {
        List<ProgressionJeiRecipe> recipes = currentRecipes();
        previousRecipes = recipes;
        if (!recipes.isEmpty()) registration.addRecipes(ProgressionRecipeCategory.TYPE, recipes);
    }

    @Override
    public void onRuntimeAvailable(IJeiRuntime jeiRuntime) {
        runtime = jeiRuntime;
        refreshRuntimeRecipes();
    }

    @Override
    public void onRuntimeRefreshed() {
        refreshRuntimeRecipes();
    }

    @Override
    public void onRuntimeUnavailable() {
        runtime = null;
        previousRecipes = List.of();
    }

    private void refreshRuntimeRecipes() {
        IJeiRuntime currentRuntime = runtime;
        if (currentRuntime == null) return;
        List<ProgressionJeiRecipe> updated = currentRecipes();
        List<ProgressionJeiRecipe> previous = previousRecipes;
        if (!previous.isEmpty()) {
            currentRuntime.getRecipeManager().hideRecipes(ProgressionRecipeCategory.TYPE, previous);
        }
        if (!updated.isEmpty()) {
            currentRuntime.getRecipeManager().addRecipes(ProgressionRecipeCategory.TYPE, updated);
        }
        previousRecipes = updated;
    }

    private static List<ProgressionJeiRecipe> currentRecipes() {
        Minecraft minecraft = Minecraft.getInstance();
        ClientLevel level = minecraft.level;
        if (level == null) return List.of();

        RecipeGraph graph;
        try {
            graph = RecipeGraphRuntimeAdapter.snapshot(level.getRecipeManager(), level.registryAccess());
        } catch (RuntimeException exception) {
            return List.of();
        }

        var foundations = new HashSet<String>(PackMasterConfig.FOUNDATIONAL_ITEMS.get());
        Map<String, Integer> declared = new HashMap<>();
        for (String entry : PackMasterConfig.DECLARED_ITEM_TIERS.get()) {
            int separator = entry.lastIndexOf('=');
            if (separator <= 0) continue;
            try {
                declared.put(entry.substring(0, separator), Integer.parseInt(entry.substring(separator + 1)));
            } catch (NumberFormatException ignored) {
                // Invalid config entries are ignored; server export reports diagnostics separately.
            }
        }

        ProgressionTierAnalyzer.Analysis tiers = ProgressionTierAnalyzer.analyze(
                graph, foundations, declared, ProgressionTierAnalyzer.DEFAULT_LABELS);

        List<ProgressionJeiRecipe> result = new ArrayList<>();
        for (RecipeDefinition recipe : graph.recipesById().values()) {
            List<List<ItemStack>> inputs = new ArrayList<>();
            for (RecipeIngredientGroup group : recipe.inputs()) {
                List<ItemStack> alternatives = new ArrayList<>();
                for (String itemId : group.alternatives()) {
                    ItemStack stack = itemStack(itemId, group.count());
                    if (!stack.isEmpty()) alternatives.add(stack);
                }
                // Fluid-only groups have no item stack to show.
                if (!alternatives.isEmpty()) inputs.add(alternatives);
            }

            List<ItemStack> outputs = new ArrayList<>();
            for (RecipeOutput output : recipe.outputs()) {
                ItemStack stack = itemStack(output.itemId(), output.count());
                if (!stack.isEmpty()) outputs.add(stack);
            }
            if (inputs.isEmpty() || outputs.isEmpty()) continue;

            String firstOutputId = recipe.outputs().get(0).itemId();
            var assignment = tiers.assignments().get(firstOutputId);
            String tierLabel = assignment == null ? "Unclassified" : assignment.label();
            result.add(new ProgressionJeiRecipe(recipe.recipeId(), tierLabel, inputs, outputs));
        }
        return List.copyOf(result);
    }

    private static ItemStack itemStack(String itemId, int count) {
        try {
            var item = BuiltInRegistries.ITEM.get(ResourceLocation.parse(itemId));
            if (item == null || item == net.minecraft.world.item.Items.AIR) return ItemStack.EMPTY;
            ItemStack stack = new ItemStack(item, Math.max(1, count));
            return stack;
        } catch (RuntimeException exception) {
            return ItemStack.EMPTY;
        }
    }
}
