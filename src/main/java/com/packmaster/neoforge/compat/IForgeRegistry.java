package com.packmaster.neoforge.compat;

import net.minecraft.core.Registry;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.resources.ResourceKey;
import net.minecraft.tags.TagKey;

import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

/**
 * Small compatibility facade for Pack Master's former Forge registry access.
 * All backing registries are Minecraft/NeoForge registries; no Forge classes are referenced.
 */
public final class IForgeRegistry<T> {
    private final Registry<T> registry;

    public IForgeRegistry(Registry<T> registry) {
        this.registry = registry;
    }

    public Set<Map.Entry<ResourceKey<T>, T>> getEntries() {
        return new LinkedHashSet<>(registry.entrySet());
    }

    public ResourceLocation getKey(T value) {
        return registry.getKey(value);
    }

    public T getValue(ResourceLocation id) {
        return registry.get(id);
    }

    public Set<ResourceLocation> getKeys() {
        return Set.copyOf(registry.keySet());
    }

    public ITagManager<T> tags() {
        return new ITagManager<>(registry);
    }

    Registry<T> backingRegistry() {
        return registry;
    }
}
