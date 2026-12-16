package com.packmaster.client.jei;

import mezz.jei.api.constants.VanillaTypes;
import mezz.jei.api.gui.builder.IRecipeLayoutBuilder;
import mezz.jei.api.gui.builder.ITooltipBuilder;
import mezz.jei.api.gui.drawable.IDrawable;
import mezz.jei.api.gui.widgets.IRecipeExtrasBuilder;
import mezz.jei.api.helpers.IGuiHelper;
import mezz.jei.api.recipe.IFocusGroup;
import mezz.jei.api.recipe.RecipeIngredientRole;
import mezz.jei.api.recipe.RecipeType;
import mezz.jei.api.recipe.category.AbstractRecipeCategory;
import mezz.jei.api.gui.ingredient.IRecipeSlotsView;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.Items;

import java.util.List;

/** JEI category that presents normalized recipe dependencies and inferred progression tiers. */
public final class ProgressionRecipeCategory extends AbstractRecipeCategory<ProgressionJeiRecipe> {
    public static final RecipeType<ProgressionJeiRecipe> TYPE =
            RecipeType.create("packmaster", "progression", ProgressionJeiRecipe.class);

    public ProgressionRecipeCategory(IGuiHelper guiHelper) {
        super(TYPE, Component.translatable("jei.packmaster.progression"),
                guiHelper.createDrawableIngredient(VanillaTypes.ITEM_STACK, Items.CRAFTING_TABLE.getDefaultInstance()),
                150, 72);
    }

    @Override
    public void setRecipe(IRecipeLayoutBuilder builder, ProgressionJeiRecipe recipe, IFocusGroup focuses) {
        int inputCount = Math.min(6, recipe.inputs().size());
        for (int i = 0; i < inputCount; i++) {
            int x = 5 + (i % 3) * 22;
            int y = 8 + (i / 3) * 22;
            List<net.minecraft.world.item.ItemStack> alternatives = recipe.inputs().get(i);
            if (alternatives.isEmpty()) continue;
            builder.addSlot(RecipeIngredientRole.INPUT, x, y)
                    .addItemStacks(alternatives)
                    .setStandardSlotBackground();
        }

        int outputCount = Math.min(2, recipe.outputs().size());
        for (int i = 0; i < outputCount; i++) {
            builder.addSlot(RecipeIngredientRole.OUTPUT, 124, 17 + i * 22)
                    .addItemStack(recipe.outputs().get(i))
                    .setOutputSlotBackground();
        }
    }

    @Override
    public void createRecipeExtras(IRecipeExtrasBuilder builder, ProgressionJeiRecipe recipe, IFocusGroup focuses) {
        builder.addText(Component.literal("Tier: " + recipe.tierLabel()), 110, 12).setPosition(5, 56);
    }

    @Override
    public void getTooltip(ITooltipBuilder tooltip, ProgressionJeiRecipe recipe,
                           IRecipeSlotsView recipeSlotsView, double mouseX, double mouseY) {
        tooltip.add(Component.literal("Recipe: " + recipe.recipeId()));
        tooltip.add(Component.literal("Progression tier: " + recipe.tierLabel()));
    }
}
