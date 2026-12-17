package com.packmaster.neoforge.compat;

import net.minecraft.core.registries.BuiltInRegistries;

/**
 * Named registry accessors retained as a Pack Master-local adapter.
 * The values are vanilla/NeoForge registries, including entries registered by other mods.
 */
public final class ForgeRegistries {
    public static final IForgeRegistry<net.minecraft.world.item.Item> ITEMS = new IForgeRegistry<>(BuiltInRegistries.ITEM);
    public static final IForgeRegistry<net.minecraft.world.level.block.Block> BLOCKS = new IForgeRegistry<>(BuiltInRegistries.BLOCK);
    public static final IForgeRegistry<net.minecraft.world.entity.EntityType<?>> ENTITY_TYPES = new IForgeRegistry<>(BuiltInRegistries.ENTITY_TYPE);
    public static final IForgeRegistry<net.minecraft.world.level.block.entity.BlockEntityType<?>> BLOCK_ENTITY_TYPES = new IForgeRegistry<>(BuiltInRegistries.BLOCK_ENTITY_TYPE);
    public static final IForgeRegistry<net.minecraft.world.item.crafting.RecipeType<?>> RECIPE_TYPES = new IForgeRegistry<>(BuiltInRegistries.RECIPE_TYPE);
    public static final IForgeRegistry<net.minecraft.world.level.material.Fluid> FLUIDS = new IForgeRegistry<>(BuiltInRegistries.FLUID);
    public static final IForgeRegistry<net.minecraft.world.entity.ai.attributes.Attribute> ATTRIBUTES = new IForgeRegistry<>(BuiltInRegistries.ATTRIBUTE);
    public static final IForgeRegistry<net.minecraft.world.item.alchemy.Potion> POTIONS = new IForgeRegistry<>(BuiltInRegistries.POTION);
    public static final IForgeRegistry<net.minecraft.sounds.SoundEvent> SOUND_EVENTS = new IForgeRegistry<>(BuiltInRegistries.SOUND_EVENT);
    public static final IForgeRegistry<net.minecraft.world.effect.MobEffect> MOB_EFFECTS = new IForgeRegistry<>(BuiltInRegistries.MOB_EFFECT);
    public static final IForgeRegistry<net.minecraft.world.entity.npc.VillagerProfession> VILLAGER_PROFESSIONS = new IForgeRegistry<>(BuiltInRegistries.VILLAGER_PROFESSION);

    private ForgeRegistries() {}
}
