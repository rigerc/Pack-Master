package com.packmaster.questgen.evidence;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

/** Deterministic mapping from resource namespaces to owning mod IDs. */
public record ModMap(
        Map<String, String> owner,
        Map<String, String> display,
        Map<String, Set<String>> namespacesByMod,
        Map<String, Set<String>> modIdsByJar) {

    public ModMap {
        owner = Collections.unmodifiableMap(new LinkedHashMap<>(owner));
        display = Collections.unmodifiableMap(new LinkedHashMap<>(display));
        Map<String, Set<String>> namespaceCopy = new LinkedHashMap<>();
        namespacesByMod.forEach((key, value) ->
                namespaceCopy.put(key, Collections.unmodifiableSet(new LinkedHashSet<>(value))));
        namespacesByMod = Collections.unmodifiableMap(namespaceCopy);
        Map<String, Set<String>> jarCopy = new LinkedHashMap<>();
        modIdsByJar.forEach((key, value) ->
                jarCopy.put(key, Collections.unmodifiableSet(new LinkedHashSet<>(value))));
        modIdsByJar = Collections.unmodifiableMap(jarCopy);
    }

    public String ownerOf(String namespace) {
        return owner.get(namespace);
    }
}
