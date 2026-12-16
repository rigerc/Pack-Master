package com.packmaster.neoforge.recipe;

import com.packmaster.common.recipe.RecipeDefinition;
import com.packmaster.common.recipe.RecipeGraph;
import com.packmaster.common.recipe.RecipeGraphBuilder;
import com.packmaster.common.recipe.RecipeIngredientGroup;
import com.packmaster.common.recipe.RecipeOutput;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.item.crafting.RecipeManager;
import net.minecraft.core.HolderLookup;

import java.util.ArrayList;
import java.util.List;

/**
 * Converts a live 1.21.1 RecipeManager snapshot to the loader-neutral recipe graph.
 *
 * Call on the logical server thread after datapacks and tags have loaded. The resulting graph is
 * immutable and safe to pass to background analysis workers.
 */
public final class RecipeGraphRuntimeAdapter {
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

    private static RecipeDefinition convert(RecipeHolder<?> holder, HolderLookup.Provider registries) {
        Recipe<?> recipe = holder.value();
        ResourceLocation id = holder.id();
        ResourceLocation type = BuiltInRegistries.RECIPE_TYPE.getKey(recipe.getType());

        List<RecipeIngredientGroup> inputs = new ArrayList<>();
        boolean opaque = false;
        boolean partial = false;
        for (Ingredient ingredient : recipe.getIngredients()) {
            List<String> alternatives = new ArrayList<>();
            String tagId = null;
            boolean custom = ingredient.isCustom();
            if (custom) opaque = true;

            if (!custom) {
                for (Ingredient.Value value : ingredient.getValues()) {
                    if (value instanceof Ingredient.TagValue tagValue) {
                        tagId = tagValue.tag().location().toString();
                    }
                }
            }

            // Ingredient#getItems resolves tag and custom ingredient alternatives in the active registry context.
            try {
                for (ItemStack stack : ingredient.getItems()) {
                    ResourceLocation itemId = BuiltInRegistries.ITEM.getKey(stack.getItem());
                    if (itemId != null && !stack.isEmpty()) alternatives.add(itemId.toString());
                }
            } catch (RuntimeException e) {
                // Custom/unsupported ingredients may not expose items.
                opaque = true;
            }

            if (alternatives.isEmpty()) {
                // A custom ingredient may not expose its full domain. Preserve its opaque status
                // instead of pretending it has no dependency.
                if (custom) opaque = true;
                else partial = true;
            }
            inputs.add(new RecipeIngredientGroup(alternatives, 1, tagId,
                    tagId == null ? null : "#" + tagId));
        }

        List<RecipeOutput> outputs = new ArrayList<>();
        try {
            ItemStack result = recipe.getResultItem(registries);
            if (!result.isEmpty()) {
                ResourceLocation outputId = BuiltInRegistries.ITEM.getKey(result.getItem());
                if (outputId != null) outputs.add(new RecipeOutput(outputId.toString(), result.getCount()));
            }
        } catch (RuntimeException ignored) {
            partial = true;
        }
        if (outputs.isEmpty()) partial = true;

        RecipeDefinition.Completeness completeness = opaque
                ? RecipeDefinition.Completeness.OPAQUE
                : partial ? RecipeDefinition.Completeness.PARTIAL
                : RecipeDefinition.Completeness.COMPLETE;

        return new RecipeDefinition(
                id.toString(),
                type == null ? "unknown:unknown" : type.toString(),
                id.getNamespace(),
                inputs,
                outputs,
                List.of(),
                List.of(),
                id.getNamespace(),
                completeness
        );
    }
}
