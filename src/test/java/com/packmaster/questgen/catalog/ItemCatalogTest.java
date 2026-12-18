package com.packmaster.questgen.catalog;

import static org.junit.jupiter.api.Assertions.*;

import com.packmaster.questgen.evidence.EvidenceIndex;
import java.util.Map;
import java.util.Set;
import java.util.List;
import org.junit.jupiter.api.Test;

class ItemCatalogTest {
    private static EvidenceIndex evidence() {
        return new EvidenceIndex(
                Set.of("example:iron_ingot"),
                Set.of("example:decor_block"),
                Set.of("example:craftable_placeholder"),
                Set.of("example:iron_ore"),
                Set.of("example:iron_ingot"),
                Set.of(),
                Set.of(),
                Map.of(
                        "example:iron_ingot", "Iron Ingot",
                        "example:iron_ingot_tooltip", "A tooltip",
                        "example:format_item", "Sulfur %s"));
    }

    @Test
    void distinguishesHoldableEvidenceFromBlockstateOnlyIds() {
        ItemCatalog catalog = new ItemCatalog(evidence(), null, Set.of("kubejs:custom_item"), List.of());
        assertTrue(catalog.registeredItems(true).contains("example:iron_ingot"));
        assertFalse(catalog.registeredItems(true).contains("example:decor_block"));
        assertTrue(catalog.registeredItems(false).contains("example:decor_block"));
        assertTrue(catalog.registeredItems(true).contains("kubejs:custom_item"));
    }

    @Test
    void junkIdsNeedPositiveObtainabilityEvidenceUnlessExplicitlySkipped() {
        ItemCatalog catalog = new ItemCatalog(evidence(), null, Set.of(),
                List.of("example:creative_*", "*:tutorial_item"));
        assertTrue(catalog.obtainable("example:craftable_placeholder"));
        assertFalse(catalog.obtainable("example:debug_card"));
        assertFalse(catalog.obtainable("example:creative_cell"));
        assertFalse(catalog.obtainable("other:tutorial_item"));
        assertTrue(catalog.obtainable("example:blood_test_tube"));
    }

    @Test
    void rejectsTooltipAndFormatStringNamesAndFallsBackToReadableId() {
        ItemCatalog catalog = new ItemCatalog(evidence(), null, Set.of(), List.of());
        assertEquals("Iron Ingot", catalog.displayName("example:iron_ingot"));
        assertEquals("Iron Ingot Tooltip", catalog.displayName("example:iron_ingot_tooltip"));
        assertEquals("Format Item", catalog.displayName("example:format_item"));
        assertEquals("AE2 Cable", ItemCatalog.pretty("ae2:ae2_cable"));
    }

    @Test
    void liveRegistryIsAuthoritativeAndStillIncludesExtraItems() {
        ItemCatalog catalog = new ItemCatalog(evidence(), Set.of("minecraft:stone"),
                Set.of("kubejs:custom"), List.of());
        assertEquals(Set.of("minecraft:stone", "kubejs:custom"), catalog.registeredItems(true));
    }
}
