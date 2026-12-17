package com.packmaster.common.recipe;

import java.util.List;
import java.util.Map;

/**
 * The machine or workstation each recipe type needs, as item ids. Where several machines
 * can run a type, the cheapest one is listed. Plain crafting is left out on purpose: small
 * recipes fit the 2x2 inventory grid, so a crafting table is not a universal requirement.
 * Ids of mods that are not installed are dropped when stations are resolved.
 */
public final class RecipeStations {
    private static final Map<String, List<String>> BY_TYPE = Map.ofEntries(
            Map.entry("minecraft:smelting", List.of("minecraft:furnace")),
            Map.entry("minecraft:blasting", List.of("minecraft:blast_furnace")),
            Map.entry("minecraft:smoking", List.of("minecraft:smoker")),
            Map.entry("minecraft:campfire_cooking", List.of("minecraft:campfire")),
            Map.entry("minecraft:stonecutting", List.of("minecraft:stonecutter")),
            Map.entry("minecraft:smithing", List.of("minecraft:smithing_table")),

            Map.entry("create:crushing", List.of("create:crushing_wheel")),
            Map.entry("create:milling", List.of("create:millstone")),
            Map.entry("create:pressing", List.of("create:mechanical_press")),
            Map.entry("create:compacting", List.of("create:mechanical_press", "create:basin")),
            Map.entry("create:mixing", List.of("create:mechanical_mixer", "create:basin")),
            Map.entry("create:cutting", List.of("create:mechanical_saw")),
            Map.entry("create:deploying", List.of("create:deployer")),
            Map.entry("create:filling", List.of("create:spout")),
            Map.entry("create:emptying", List.of("create:item_drain")),
            Map.entry("create:splashing", List.of("create:encased_fan")),
            Map.entry("create:haunting", List.of("create:encased_fan")),
            Map.entry("create:sandpaper_polishing", List.of("create:sand_paper")),
            Map.entry("create:mechanical_crafting", List.of("create:mechanical_crafter"))
    );

    /** Create's blaze burner heat levels, by the name Create serializes them under. */
    private static final Map<String, List<String>> CREATE_HEAT = Map.of(
            "heated", List.of("create:blaze_burner"),
            "superheated", List.of("create:blaze_burner", "create:blaze_cake"));

    private RecipeStations() {}

    public static List<String> forType(String recipeType) {
        return BY_TYPE.getOrDefault(recipeType, List.of());
    }

    public static List<String> forCreateHeat(String heatCondition) {
        return CREATE_HEAT.getOrDefault(heatCondition, List.of());
    }
}
