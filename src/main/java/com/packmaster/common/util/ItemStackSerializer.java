package com.packmaster.common.util;

import com.google.gson.JsonObject;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import com.packmaster.neoforge.compat.ForgeRegistries;

/**
 * Shared utility for serializing ItemStacks to JSON.
 * Used by RecipeDumper, VillagerTradeDumper, AdvancementDumper, and others.
 */
public final class ItemStackSerializer {

    private ItemStackSerializer() {}

    /**
     * Serialize an ItemStack to a JSON object with item, count, and an optional component_patch field.
     */
    public static JsonObject serialize(ItemStack stack) {
        JsonObject json = new JsonObject();
        if (stack == null || stack.isEmpty()) {
            json.addProperty("item", "minecraft:air");
            json.addProperty("count", 0);
            return json;
        }
        ResourceLocation itemId = ForgeRegistries.ITEMS.getKey(stack.getItem());
        json.addProperty("item", itemId != null ? itemId.toString() : "unknown");
        json.addProperty("count", stack.getCount());
        // Only what differs from the item's defaults: getComponents() always includes the
        // prototype (max stack size, rarity, ...), which says nothing about this stack.
        if (!stack.getComponentsPatch().isEmpty()) {
            json.addProperty("component_patch", stack.getComponentsPatch().toString());
        }
        return json;
    }
}
