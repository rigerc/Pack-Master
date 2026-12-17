package com.packmaster.neoforge.compat;

import net.minecraft.core.Registry;
import net.minecraft.core.HolderSet;
import net.minecraft.tags.TagKey;

import java.util.Collection;

/** Read-only tag lookup over the live registry snapshot. */
public final class ITagManager<T> {
    private final Registry<T> registry;

    ITagManager(Registry<T> registry) {
        this.registry = registry;
    }

    public Collection<TagKey<T>> getTagNames() {
        return registry.getTagNames().toList();
    }

    public ITag<T> getTag(TagKey<T> key) {
        return registry.getTag(key).map(ITag::new).orElse(null);
    }
}
