package com.packmaster.neoforge.compat;

import net.minecraft.core.Holder;
import net.minecraft.core.HolderSet;

import java.util.Iterator;
import java.util.NoSuchElementException;

/** Iterable view over a registry tag's holders. */
public final class ITag<T> implements Iterable<T> {
    private final HolderSet.Named<T> holders;

    ITag(HolderSet.Named<T> holders) {
        this.holders = holders;
    }

    public boolean contains(T value) {
        return holders.stream().anyMatch(holder -> holder.value() == value || holder.value().equals(value));
    }

    @Override
    public Iterator<T> iterator() {
        Iterator<Holder<T>> iterator = holders.iterator();
        return new Iterator<>() {
            @Override public boolean hasNext() { return iterator.hasNext(); }
            @Override public T next() {
                if (!hasNext()) throw new NoSuchElementException();
                return iterator.next().value();
            }
        };
    }
}
