package com.packmaster.common.analysis;

import com.packmaster.PackMaster;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.SpawnEggItem;
import com.packmaster.common.recipe.RecipeDefinition;
import com.packmaster.common.recipe.RecipeIngredientGroup;
import com.packmaster.common.recipe.RecipeNodeIds;
import com.packmaster.common.recipe.RecipeOutput;
import com.packmaster.neoforge.recipe.RecipeGraphRuntimeAdapter;
import com.packmaster.neoforge.compat.ForgeRegistries;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * In-memory index of game data for fast analysis queries.
 * Built lazily on first query from live registries and RecipeManager.
 * Invalidated on server stop.
 */
public class GameDataIndex {

    private static volatile GameDataIndex instance;

    // Recipe indexes
    private final Map<ResourceLocation, List<ResourceLocation>> outputToRecipes = new HashMap<>();
    private final Map<ResourceLocation, List<ResourceLocation>> inputToRecipes = new HashMap<>();

    // Mod contribution counts
    private final Map<String, int[]> modCounts = new LinkedHashMap<>(); // [items, blocks, entities, recipes]
    private static final int IDX_ITEMS = 0, IDX_BLOCKS = 1, IDX_ENTITIES = 2, IDX_RECIPES = 3;

    // Spawn egg mapping
    private final Set<ResourceLocation> entitiesWithSpawnEggs = new HashSet<>();

    // All items/blocks/entities for iteration
    private final Set<ResourceLocation> allItemIds = new LinkedHashSet<>();
    private final Set<ResourceLocation> allBlockIds = new LinkedHashSet<>();
    private final Set<ResourceLocation> allEntityIds = new LinkedHashSet<>();
    private final Set<ResourceLocation> itemsWithRecipeOutput = new HashSet<>();

    // Display name cache
    private final Map<ResourceLocation, String> displayNames = new ConcurrentHashMap<>();

    private GameDataIndex() {}

    public static GameDataIndex get(MinecraftServer server) {
        if (instance != null) return instance;
        synchronized (GameDataIndex.class) {
            if (instance != null) return instance;
            instance = new GameDataIndex();
            instance.build(server);
            return instance;
        }
    }

    public static void invalidate() {
        instance = null;
        com.packmaster.common.categorize.ItemCategorizer.clearCache();
    }

    private void build(MinecraftServer server) {
        long start = System.currentTimeMillis();

        // Index items
        for (var entry : ForgeRegistries.ITEMS.getEntries()) {
            ResourceLocation id = entry.getKey().location();
            allItemIds.add(id);
            modCounts.computeIfAbsent(id.getNamespace(), k -> new int[4])[IDX_ITEMS]++;

            // Spawn egg check
            if (entry.getValue() instanceof SpawnEggItem eggItem) {
                var entityType = eggItem.getType(eggItem.getDefaultInstance());
                if (entityType != null) {
                    ResourceLocation entityId = ForgeRegistries.ENTITY_TYPES.getKey(entityType);
                    if (entityId != null) {
                        entitiesWithSpawnEggs.add(entityId);
                    }
                }
            }

            // Cache display name
            try {
                displayNames.put(id, new ItemStack(entry.getValue()).getHoverName().getString());
            } catch (Exception ignored) {}
        }

        // Index blocks
        for (var entry : ForgeRegistries.BLOCKS.getEntries()) {
            ResourceLocation id = entry.getKey().location();
            allBlockIds.add(id);
            modCounts.computeIfAbsent(id.getNamespace(), k -> new int[4])[IDX_BLOCKS]++;
        }

        // Index entities
        for (var entry : ForgeRegistries.ENTITY_TYPES.getEntries()) {
            ResourceLocation id = entry.getKey().location();
            allEntityIds.add(id);
            modCounts.computeIfAbsent(id.getNamespace(), k -> new int[4])[IDX_ENTITIES]++;
        }

        // Index recipes
        try {
            var recipeManager = server.getRecipeManager();
            var registryAccess = server.registryAccess();

            for (var holder : recipeManager.getRecipes()) {
                ResourceLocation recipeId = holder.id();
                modCounts.computeIfAbsent(recipeId.getNamespace(), k -> new int[4])[IDX_RECIPES]++;

                // Every item output (secondary and chance outputs included) and every distinct
                // input item, read through the same extraction as the recipe datasets.
                RecipeDefinition normalized;
                try {
                    normalized = RecipeGraphRuntimeAdapter.convert(holder, registryAccess);
                } catch (Exception e) {
                    continue;
                }
                // The output index (and so the duplicate-output report) keys on the primary
                // output only: a by-product shared with other recipes is not a recipe conflict.
                boolean primary = true;
                for (RecipeOutput output : normalized.outputs()) {
                    if (output.isFluid()) continue;
                    ResourceLocation outputId = ResourceLocation.tryParse(output.itemId());
                    if (outputId == null) continue;
                    itemsWithRecipeOutput.add(outputId);
                    if (primary) {
                        outputToRecipes.computeIfAbsent(outputId, k -> new ArrayList<>()).add(recipeId);
                        primary = false;
                    }
                }

                Set<ResourceLocation> inputs = new TreeSet<>();
                for (RecipeIngredientGroup group : normalized.inputs()) {
                    for (String alternative : group.alternatives()) {
                        if (RecipeNodeIds.isFluid(alternative)) continue;
                        ResourceLocation inputId = ResourceLocation.tryParse(alternative);
                        if (inputId != null) inputs.add(inputId);
                    }
                }
                for (ResourceLocation inputId : inputs) {
                    inputToRecipes.computeIfAbsent(inputId, k -> new ArrayList<>()).add(recipeId);
                }
            }
        } catch (Exception e) {
            PackMaster.LOGGER.warn("Failed to index recipes: {}", e.getMessage());
        }

        long elapsed = System.currentTimeMillis() - start;
        PackMaster.LOGGER.info("GameDataIndex built in {}ms: {} items, {} blocks, {} entities",
                elapsed, allItemIds.size(), allBlockIds.size(), allEntityIds.size());
    }

    // --- Accessors ---

    public Map<ResourceLocation, List<ResourceLocation>> getOutputToRecipes() { return Collections.unmodifiableMap(outputToRecipes); }
    public Map<ResourceLocation, List<ResourceLocation>> getInputToRecipes() { return Collections.unmodifiableMap(inputToRecipes); }
    public Map<String, int[]> getModCounts() { return Collections.unmodifiableMap(modCounts); }
    public Set<ResourceLocation> getEntitiesWithSpawnEggs() { return Collections.unmodifiableSet(entitiesWithSpawnEggs); }
    public Set<ResourceLocation> getAllItemIds() { return Collections.unmodifiableSet(allItemIds); }
    public Set<ResourceLocation> getAllBlockIds() { return Collections.unmodifiableSet(allBlockIds); }
    public Set<ResourceLocation> getAllEntityIds() { return Collections.unmodifiableSet(allEntityIds); }
    public Set<ResourceLocation> getItemsWithRecipeOutput() { return Collections.unmodifiableSet(itemsWithRecipeOutput); }
    public Map<ResourceLocation, String> getDisplayNames() { return Collections.unmodifiableMap(displayNames); }

    public List<ResourceLocation> recipesFor(ResourceLocation outputItem) {
        return outputToRecipes.getOrDefault(outputItem, Collections.emptyList());
    }

    public List<ResourceLocation> recipesUsing(ResourceLocation inputItem) {
        return inputToRecipes.getOrDefault(inputItem, Collections.emptyList());
    }

    public String getDisplayName(ResourceLocation itemId) {
        return displayNames.getOrDefault(itemId, itemId.getPath());
    }
}
