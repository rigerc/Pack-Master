package com.packmaster.questgen.evidence;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

/**
 * Immutable evidence gathered from mod and vanilla JAR resources.
 *
 * <p>Model evidence, blockstate evidence and holdable-item evidence remain
 * separate: a blockstate alone does not prove that an item can be held.</p>
 */
public record EvidenceIndex(
        Set<String> model,
        Set<String> state,
        Set<String> result,
        Set<String> ingredient,
        Set<String> tagged,
        Set<String> loot,
        Set<String> advance,
        Map<String, String> lang) {

    public EvidenceIndex {
        model = immutableSet(model);
        state = immutableSet(state);
        result = immutableSet(result);
        ingredient = immutableSet(ingredient);
        tagged = immutableSet(tagged);
        loot = immutableSet(loot);
        advance = immutableSet(advance);
        lang = Collections.unmodifiableMap(new LinkedHashMap<>(lang));
    }

    public Set<String> holdable() {
        Set<String> ids = new LinkedHashSet<>(model);
        ids.addAll(result);
        ids.addAll(ingredient);
        ids.addAll(tagged);
        ids.addAll(loot);
        ids.addAll(advance);
        return Collections.unmodifiableSet(ids);
    }

    public Set<String> hard() {
        Set<String> ids = new LinkedHashSet<>(holdable());
        ids.addAll(state);
        return Collections.unmodifiableSet(ids);
    }

    public boolean hasHoldableEvidence(String itemId) {
        return model.contains(itemId) || result.contains(itemId)
                || ingredient.contains(itemId) || tagged.contains(itemId)
                || loot.contains(itemId) || advance.contains(itemId);
    }

    private static Set<String> immutableSet(Set<String> values) {
        return Collections.unmodifiableSet(new LinkedHashSet<>(values));
    }
}
