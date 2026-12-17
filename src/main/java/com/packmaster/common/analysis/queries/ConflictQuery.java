package com.packmaster.common.analysis.queries;

import net.minecraft.core.Registry;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.enchantment.Enchantment;

import java.util.*;

public final class ConflictQuery {
    private ConflictQuery() {}

    public record EnchantmentConflict(ResourceLocation enchA, ResourceLocation enchB) {}

    /** Find all incompatible pairs in the supplied live dynamic enchantment registry. */
    public static List<EnchantmentConflict> enchantmentConflicts(
            String namespace, Registry<Enchantment> registry) {
        List<EnchantmentConflict> conflicts = new ArrayList<>();
        List<Map.Entry<ResourceLocation, Enchantment>> enchantments = new ArrayList<>();

        for (var entry : registry.entrySet()) {
            ResourceLocation id = entry.getKey().location();
            if (namespace != null && !id.getNamespace().equals(namespace)) continue;
            enchantments.add(Map.entry(id, entry.getValue()));
        }
        enchantments.sort(Map.Entry.comparingByKey());

        for (int i = 0; i < enchantments.size(); i++) {
            var a = enchantments.get(i);
            for (int j = i + 1; j < enchantments.size(); j++) {
                var b = enchantments.get(j);
                if (!Enchantment.areCompatible(registry.wrapAsHolder(a.getValue()),
                        registry.wrapAsHolder(b.getValue()))) {
                    conflicts.add(new EnchantmentConflict(a.getKey(), b.getKey()));
                }
            }
        }
        return conflicts;
    }
}
