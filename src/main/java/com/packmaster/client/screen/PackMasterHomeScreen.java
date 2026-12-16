package com.packmaster.client.screen;

import dev.watdafawx.mcmcp.ghost.GhostScreen;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.List;

/** Pack Master sections reachable from the bundled MC-MCP ghost-builder screen. */
public final class PackMasterHomeScreen extends Screen {
    private static final List<String> SECTIONS = List.of("overview", "recipes", "progression", "quests");
    private final Screen parent;
    private String section;

    public PackMasterHomeScreen(Screen parent, String section) {
        super(Component.literal("Pack Master"));
        this.parent = parent;
        this.section = SECTIONS.contains(section) ? section : "overview";
    }

    @Override
    protected void init() {
        int left = this.width / 2 - 190;
        int top = Math.max(28, this.height / 2 - 96);
        String[] labels = {"Overview", "Recipe Explorer", "Progression", "Quest Authoring"};
        int[] widths = {82, 112, 88, 112};
        int x = this.width / 2 - (82 + 112 + 88 + 112 + 18) / 2;
        for (int i = 0; i < SECTIONS.size(); i++) {
            final String next = SECTIONS.get(i);
            int w = widths[i];
            addRenderableWidget(Button.builder(Component.literal(labels[i]), b -> {
                section = next;
                rebuildWidgets();
            }).bounds(x, top, w, 20).build());
            x += w + 6;
        }
        addRenderableWidget(Button.builder(Component.literal("Back to MC-MCP"), b -> this.minecraft.setScreen(parent))
                .bounds(this.width / 2 - 70, this.height - 34, 140, 20).build());
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        renderBackground(graphics, mouseX, mouseY, partialTick);
        int panelWidth = Math.min(520, this.width - 32);
        int panelHeight = Math.min(230, this.height - 48);
        int left = this.width / 2 - panelWidth / 2;
        int top = this.height / 2 - panelHeight / 2;
        graphics.fill(left, top, left + panelWidth, top + panelHeight, 0xD8101018);
        graphics.renderOutline(left, top, panelWidth, panelHeight, 0xFF7070B0);
        graphics.drawCenteredString(this.font, this.title, this.width / 2, top + 12, 0xFFFFFFFF);
        super.render(graphics, mouseX, mouseY, partialTick);

        int textTop = top + 58;
        int textWidth = panelWidth - 48;
        for (String line : lines()) {
            for (var wrapped : this.font.split(Component.literal(line), textWidth)) {
                graphics.drawString(this.font, wrapped, left + 24, textTop, 0xFFE0E0E0);
                textTop += 10;
            }
            textTop += 4;
        }
    }

    private List<String> lines() {
        return switch (section) {
            case "recipes" -> List.of(
                    "RECIPE EXPLORER",
                    "Live recipe graph: producer and consumer indexes, ingredient groups (AND),",
                    "alternative ingredients (OR), tag provenance, bounded dependency chains,",
                    "and cycle diagnostics.",
                    "MCP tools: pm_recipe_graph_summary, pm_recipe_producers, pm_recipe_consumers,",
                    "pm_recipe_dependencies, pm_production_chains.");
            case "progression" -> List.of(
                    "PROGRESSION",
                    "Foundational items and declared tier overrides seed conservative inference.",
                    "Derived assignments include evidence, confidence, and warnings; unresolved",
                    "items and recipe cycles remain explicitly unclassified/diagnosed.",
                    "MCP tools: pm_progression_tier and pm_recipe_graph_summary.");
            case "quests" -> List.of(
                    "QUEST AUTHORING",
                    "Target-agnostic quest schema and objective/reward catalogs. No quest instances",
                    "are created or written by this preview; a downstream quest system maps types",
                    "to its own runtime semantics.",
                    "MCP tool: pm_quest_authoring_preview",
                    "MCP resource: packmaster://quest-authoring/schema",
                    "Objective types: acquire, produce, consume, visit, defeat, complete, custom.",
                    "Reward types: item, experience, command, unlock_recipe, custom.");
            default -> List.of(
                    "PACK MASTER + MC-MCP",
                    "MC-MCP remains the single MCP transport for client/singleplayer and",
                    "dedicated-server sessions. Existing profiling, world inspection, chat, ghost",
                    "builder, and optional action tools are retained.",
                    "Pack Master adds read-only pm_* tools, resources, and prompts for datasets,",
                    "recipe graphs, progression, and quest-authoring previews.",
                    "Client MCP: http://127.0.0.1:47860/mcp",
                    "Dedicated server MCP: http://127.0.0.1:47870/mcp",
                    "Remote dedicated-server access requires the configured bearer token and allowlist.",
                    "MC-MCP actions remain disabled by default; enable them in config/mcmcp-common.toml.");
        };
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
