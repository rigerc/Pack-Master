package com.packmaster.client.jei;

import net.minecraft.world.item.ItemStack;

import java.util.List;

/** Client presentation model for one normalized recipe-graph edge. */
public record ProgressionJeiRecipe(
        String recipeId,
        String tierLabel,
        List<List<ItemStack>> inputs,
        List<ItemStack> outputs
) {
    public ProgressionJeiRecipe {
        inputs = inputs.stream().map(group -> group.stream().map(ItemStack::copy).toList()).toList();
        outputs = outputs.stream().map(ItemStack::copy).toList();
    }
}
