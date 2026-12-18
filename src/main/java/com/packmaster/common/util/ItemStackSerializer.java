package com.packmaster.common.util;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.mojang.serialization.JsonOps;
import net.minecraft.core.component.DataComponentPatch;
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
            JsonElement patch = serializePatch(stack.getComponentsPatch());
            if (patch != null) {
                json.add("component_patch", patch);
            } else {
                json.addProperty("component_patch", stack.getComponentsPatch().toString());
            }
        }
        return json;
    }

    /**
     * Encodes the component patch through its codec, so the data is real JSON in a
     * stable key order. {@code toString()} printed object identity hash codes, which
     * made the same stack differ between server launches.
     */
    private static JsonElement serializePatch(DataComponentPatch patch) {
        try {
            JsonElement encoded = DataComponentPatch.CODEC
                    .encodeStart(JsonOps.INSTANCE, patch)
                    .result()
                    .orElse(null);
            if (encoded != null && encoded.isJsonObject() && encoded.getAsJsonObject().size() > 0) {
                return StableJson.sortKeys(encoded);
            }
        } catch (RuntimeException e) {
            // Fall through to a plain description rather than failing the dump entry.
        }
        return null;
    }
}
