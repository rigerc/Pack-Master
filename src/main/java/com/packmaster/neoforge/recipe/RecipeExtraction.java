package com.packmaster.neoforge.recipe;

import com.packmaster.common.recipe.RecipeIngredientGroup;
import com.packmaster.common.recipe.RecipeNodeIds;
import com.packmaster.common.recipe.RecipeOutput;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.Ingredient;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.crafting.SizedFluidIngredient;
import net.neoforged.neoforge.fluids.crafting.TagFluidIngredient;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * Mutable accumulator for one recipe's normalized inputs, outputs and stations. Extractors
 * feed it Minecraft/NeoForge objects; it converts them to graph node ids and records
 * whether anything could not be resolved.
 */
public final class RecipeExtraction {
    private final List<RecipeIngredientGroup> inputs = new ArrayList<>();
    private final List<RecipeOutput> outputs = new ArrayList<>();
    private final Set<String> stations = new TreeSet<>();
    private boolean opaque;
    private boolean partial;

    /** Adds an item ingredient slot that consumes {@code count} matching items. Empty ingredients are skipped. */
    public void addItemIngredient(Ingredient ingredient, int count) {
        if (ingredient == null || count < 1) return;
        boolean custom = ingredient.isCustom();
        if (custom) opaque = true;
        // Vanilla's Ingredient#isEmpty() resolves tag contents; an unbound tag reads as empty,
        // so only skip ingredients that have no values at all.
        if (!custom && ingredient.getValues().length == 0) return;

        String tagId = null;
        if (!custom) {
            for (Ingredient.Value value : ingredient.getValues()) {
                if (value instanceof Ingredient.TagValue tagValue) {
                    // Keep a tag reference only when it is the whole ingredient; for compound
                    // ingredients the alternatives already carry the full set.
                    tagId = ingredient.getValues().length == 1 ? tagValue.tag().location().toString() : null;
                }
            }
        }

        List<String> alternatives = new ArrayList<>();
        try {
            // Ingredient#getItems resolves tag and custom ingredient alternatives in the active registry context.
            for (ItemStack stack : ingredient.getItems()) {
                if (stack.isEmpty()) continue;
                ResourceLocation itemId = BuiltInRegistries.ITEM.getKey(stack.getItem());
                alternatives.add(itemId.toString());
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
        inputs.add(new RecipeIngredientGroup(alternatives, count, tagId, tagId == null ? null : "#" + tagId));
    }

    /** Adds a fluid ingredient; its count is the amount in millibuckets times {@code multiplier}. */
    public void addFluidIngredient(SizedFluidIngredient ingredient, int multiplier) {
        if (ingredient == null || multiplier < 1) return;
        String tagId = ingredient.ingredient() instanceof TagFluidIngredient tag
                ? RecipeNodeIds.fluid(tag.tag().location().toString()) : null;
        List<String> alternatives = new ArrayList<>();
        try {
            for (FluidStack stack : ingredient.ingredient().getStacks()) {
                if (stack.isEmpty()) continue;
                alternatives.add(RecipeNodeIds.fluid(BuiltInRegistries.FLUID.getKey(stack.getFluid()).toString()));
            }
        } catch (RuntimeException e) {
            opaque = true;
        }
        if (alternatives.isEmpty()) partial = true;
        int amount = Math.max(1, ingredient.amount()) * multiplier;
        inputs.add(new RecipeIngredientGroup(alternatives, amount, tagId, tagId == null ? null : "#" + tagId));
    }

    public void addItemOutput(ItemStack stack, double chance) {
        if (stack == null || stack.isEmpty() || !(chance > 0)) return;
        ResourceLocation id = BuiltInRegistries.ITEM.getKey(stack.getItem());
        outputs.add(new RecipeOutput(id.toString(), stack.getCount(), Math.min(1.0, chance)));
    }

    public void addFluidOutput(FluidStack stack) {
        if (stack == null || stack.isEmpty()) return;
        ResourceLocation id = BuiltInRegistries.FLUID.getKey(stack.getFluid());
        outputs.add(new RecipeOutput(RecipeNodeIds.fluid(id.toString()), stack.getAmount()));
    }

    /** Adds a station when it names a registered item, so absent mods leave no dangling ids. */
    public void addStation(String itemId) {
        ResourceLocation id = ResourceLocation.tryParse(itemId);
        if (id != null && BuiltInRegistries.ITEM.containsKey(id)) stations.add(itemId);
    }

    public void markPartial() { partial = true; }
    public void markOpaque() { opaque = true; }

    boolean opaque() { return opaque; }
    boolean partial() { return partial; }
    List<RecipeOutput> outputs() { return outputs; }
    List<String> stations() { return List.copyOf(stations); }

    /**
     * Inputs with identical groups merged into one group whose count is their sum: a shaped
     * recipe's eight plank slots, or Create's repeated-ingredient form of "9 nuggets".
     */
    List<RecipeIngredientGroup> mergedInputs() {
        Map<GroupKey, Integer> counts = new LinkedHashMap<>();
        for (RecipeIngredientGroup group : inputs) {
            counts.merge(new GroupKey(group.alternatives(), group.tagId(), group.sourceDefinition()),
                    group.count(), Integer::sum);
        }
        List<RecipeIngredientGroup> merged = new ArrayList<>(counts.size());
        counts.forEach((key, count) -> merged.add(
                new RecipeIngredientGroup(key.alternatives(), count, key.tagId(), key.sourceDefinition())));
        return merged;
    }

    private record GroupKey(List<String> alternatives, String tagId, String sourceDefinition) {}
}
