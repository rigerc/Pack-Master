package com.packmaster.common.recipe;

/**
 * Recipe graph node ids. Items use their plain registry id ({@code minecraft:iron_ingot});
 * fluids are prefixed ({@code fluid:minecraft:water}) so an item and a fluid that share a
 * registry id never collapse into one node.
 */
public final class RecipeNodeIds {
    public static final String FLUID_PREFIX = "fluid:";

    private RecipeNodeIds() {}

    public static String fluid(String fluidId) {
        return FLUID_PREFIX + fluidId;
    }

    public static boolean isFluid(String nodeId) {
        return nodeId != null && nodeId.startsWith(FLUID_PREFIX);
    }

    /** "fluid" or "item". */
    public static String kind(String nodeId) {
        return isFluid(nodeId) ? "fluid" : "item";
    }

    /** The registry id behind a node id: the fluid id for fluid nodes, the id itself otherwise. */
    public static String registryId(String nodeId) {
        return isFluid(nodeId) ? nodeId.substring(FLUID_PREFIX.length()) : nodeId;
    }
}
