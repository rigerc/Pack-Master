package com.packmaster.forge.dumper.loot;

import com.google.gson.JsonElement;
import com.packmaster.PackMaster;
import com.mojang.serialization.JsonOps;
import net.minecraft.core.RegistryAccess;
import net.minecraft.resources.RegistryOps;
import net.minecraft.world.level.storage.loot.LootTable;

/** Serializes loot tables through the 1.21.1 Mojang codec and live registry context. */
public final class LootTableSerializer {
    private LootTableSerializer() {}

    public static JsonElement serialize(LootTable table, RegistryAccess registries) {
        if (table == null || registries == null) return null;
        return LootTable.DIRECT_CODEC
                .encodeStart(RegistryOps.create(JsonOps.INSTANCE, registries), table)
                .resultOrPartial(message -> PackMaster.LOGGER.warn("Loot table serialization: {}", message))
                .orElse(null);
    }
}
