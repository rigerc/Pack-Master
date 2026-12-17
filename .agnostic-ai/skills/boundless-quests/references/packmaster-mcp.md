# Using Pack Master's MCP tools

Pack Master (mod id `packmaster`) ships MC-MCP inside its jar and adds
read-only `pm_*` tools to it. With the game running, an agent can ask the
live game for real item ids, recipes, production chains and progression tiers
instead of guessing them. This is the best source of ids and quest order when
it is available.

## Contents

- [Availability and connection](#availability-and-connection)
- [Tools](#tools)
- [Using them for a Boundless book](#using-them-for-a-boundless-book)
- [Mapping Pack Master's quest schema to Boundless](#mapping-pack-masters-quest-schema-to-boundless)
- [Base MC-MCP tools that help](#base-mc-mcp-tools-that-help)
- [Limits](#limits)

## Availability and connection

- The MCP tools come with Pack Master's **NeoForge 1.21.1** build (MC-MCP
  bundled). The Forge 1.20.1 release has no MCP server: use `/pm dump` and
  `/pm search` there (see SKILL.md, step 2).
- Endpoints, live only while the game runs:
  - client or singleplayer: `http://127.0.0.1:47860/mcp`
  - dedicated server: `http://127.0.0.1:47870/mcp`, bearer token from
    `config/mcmcp-common.toml`
- **Find the tools by suffix.** Their full names depend on what the MCP
  server was called when it was registered (for example
  `mcp__minecraft__pm_status` or `mcp__packmaster__pm_status`). Search the
  available tools for `pm_status`; if your client defers tools, run a tool
  search for `pm_status` first. No `pm_*` tools = no Pack Master MCP in this
  session: fall back to dumps and jars, and tell the user that starting the
  game with Pack Master would give verified ids.
- MC-MCP's mod id is `mcmcp` in both Pack Master's jar and the standalone
  MC-MCP mod. Don't install both in one instance.
- Every `pm_*` tool needs a loaded world. Before that they fail with "no
  active world/server; join a world or start a dedicated server". Ask the
  user to join a world; don't launch the game unasked.

## Tools

All are read-only: none writes files or runs commands.

| Tool | Arguments | Returns | Use it for |
|------|-----------|---------|------------|
| `pm_status` | none | game version, `server_available`, dataset ids, recipe and item counts, tier assignment, unclassified and cycle counts | First call: is the world loaded, how big is the graph |
| `pm_datasets` | none | dataset ids and descriptions | Knowing what `/pm dump <dataset>` can write |
| `pm_recipe_graph_summary` | none | counts, the unclassified item list, recipe cycles | Seeing which items have no tier (often many) |
| `pm_recipe_producers` | `item` | recipes producing it: `recipeId`, `recipeType`, `namespace`, `inputs` (AND groups of OR alternatives), `outputs`, `stationIds`, `completeness` | "How is X made, and in which machine?" |
| `pm_recipe_consumers` | `item` | recipes using it | "What does X unlock?", choosing the next quest |
| `pm_recipe_dependencies` | `item`, `direction` (`upstream` or `downstream`), `max_depth` 1-8 (default 4), `max_nodes` 1-500 (default 100) | set of item ids reached | Everything a goal needs, or everything an item feeds |
| `pm_production_chains` | `item`, `max_depth` 0-8 (default 4), `max_nodes` 1-500 (default 100) | chains: per recipe, `requiredGroups` with `count`, `tagId`, `alternatives`, sub-chains, `cycle` and `depthLimited` flags | Laying out a questline backwards from a goal item |
| `pm_progression_tier` | `item` | `tier` (0 Foundational, 1 Basic, 2 Intermediate, 3 Advanced, 4 Endgame), `label`, `minimumRecipeDepth`, `source`, `confidence`, `evidence`, `warnings`; or `classified: false` | Tree column, list group and reward size |
| `pm_quest_authoring_preview` | none | target-agnostic quest JSON Schema, objective and reward type catalogs, **the whole recipe graph**, an item catalog with tiers, and a validation report | Rarely; it is very large. See Limits |

Items are resource locations (`minecraft:iron_ingot`); fluids take a `fluid:`
prefix (`fluid:minecraft:water`).

Resources (read with your client's MCP resource tool): `packmaster://status`,
`packmaster://datasets`, `packmaster://recipe-graph/summary`,
`packmaster://progression` (every tier assignment; large), and
`packmaster://quest-authoring/schema` (schema and type catalogs only; small).

Prompts: `pm_analyze_progression(item)` and `pm_design_questline(goal,
starting_item?)`. These produce Pack Master's target-agnostic draft; this
skill turns it into Boundless JSON (mapping below).

## Using them for a Boundless book

1. **Check the session.** `pm_status`: `server_available: true` and a
   non-zero `recipe_count`. Note `unclassified_items` and `cycle_count`.
2. **Verify every id** used in `collect`, `submit`, `icon` and reward
   `items`: `pm_recipe_producers` or `pm_recipe_consumers` on the id. An item
   with neither may still be real (a raw drop or worldgen block), so for
   those check the mod's lang file or `/pm search`. Entities, biomes,
   dimensions and advancements are not in the recipe graph: use dumps or
   jars for them.
3. **Order a tab from a goal.** Pick the tab's goal item (the mod's
   flagship machine or tool) and run `pm_production_chains` on it. Each
   recipe step with a meaningful item becomes a candidate quest. Its
   `requiredGroups` become that quest's `dependencies`, and `alternatives` in
   one group become one objective with `acceptedItems` or a `#tag` (from
   `tagId`). Skip trivial intermediates (nuggets, plates of the same metal):
   don't quest every crafting step.
4. **Place quests with tiers.** `pm_progression_tier` per candidate:
   - list tab: one sub-category per tier label (Basic, Intermediate, ...),
     file numbers ascending with tier.
   - tree tab: tier is a lower bound on the column; `tree_layout.py` already
     puts dependents right of their dependencies, and tier bands work as
     sub-categories (set `sub-category` to the tier label, then lay out).
   - reward size scales with tier: tier 0-1 starter amounts, 2 mid, 3-4
     premium (see schema.md, Rewards).
   Treat `confidence` other than high and any `warnings` as uncertain: say so
   in the plan, and follow the mod's advancement order where they disagree.
5. **Pick rewards** from `pm_recipe_consumers` of the quest's item: the
   things a player can make next are useful rewards (a Create quest paying
   shafts and cogwheels). Verify each reward id the same way.
6. **Find gaps.** `pm_recipe_dependencies` upstream on the goal lists every
   input. Inputs that no quest covers and that need outside knowledge (a
   machine, a fluid, a worldgen resource) need their own quest.

## Mapping Pack Master's quest schema to Boundless

`pm_design_questline` and `pm_quest_authoring_preview` use a target-agnostic
schema (`id`, `title`, `description`, `completion: all|any`, `objectives[]`
with `type` and `target {kind, id}`, `rewards[]`). Convert:

| Pack Master | Boundless |
|-------------|-----------|
| quest `title` | `name` |
| `completion: all` | normal `completion.complete` (always AND) |
| `completion: any` | no OR in Boundless: split into optional quests, or one objective with `acceptedItems` when they are items of one kind |
| objective `acquire` (item) | `{"collect": id, "count": n}` |
| objective `produce` (item) | `collect` too (Boundless can't tell crafted from found); say "craft" in the description |
| objective `consume` (item) | `{"submit": id, "count": n}` |
| objective `visit` (dimension) | `{"dimension": id}`; a biome is `{"biome": id}`; a structure has no direct kind: use an `achieve` advancement or `observe` a block |
| objective `defeat` (entity) | `{"kill": id, "count": n}` |
| objective `complete` (advancement) | `{"achieve": id}` |
| objective `depends_on` (between objectives) | no equivalent: split into quests with `dependencies` |
| reward `item` | `reward.items[]` entry |
| reward `experience` | `"exp": "points", "count": n` |
| reward `command` | `reward.commands[]` with a `title` |
| reward `unlock_recipe` | `reward.commands[]`: `recipe give @s <id>` with a title |
| `custom` (either) | decide case by case; usually a `check` objective or no reward |

Keep Pack Master's `id` only if it fits Boundless rules (`[a-z0-9_]`, global,
no clash with the built-in pack); otherwise make a new one.

## Base MC-MCP tools that help

The same server also carries MC-MCP's own tools. Useful for quest work:

- `status` and `mods(filter)`: confirm Boundless is loaded (`boundless`) and
  its version.
- `registry_blocks(namespace, query)`: real block ids, for `observe`
  objectives and icons.
- `screen`, `screenshot(name)`: check what a tree tab actually looks like
  after `/boundless reload` (open the book first; screenshots land in
  `<game>/screenshots/`).
- `run_command(command)`: runs `boundless reload`, `boundless redeem <id>`
  and similar without a slash. It is an action tool and **off by default**
  (`actions` and `actionsCommands` in `config/mcmcp-common.toml`). Don't ask
  the user to enable it just for this; give them the commands to type
  instead, unless they've already turned it on.

## Limits

- **Recipes only.** The graph knows crafting and machine recipes the game
  registered (KubeJS and datapacks included, since it reads the live game).
  Loot, mob drops, worldgen and trades are not in it: a raw ore with no
  producer is normal, not a missing item.
- **Tiers are conservative.** Many items stay unclassified, and inference
  depends on `[progression] foundational_items` in
  `config/packmaster-common.toml` (a `NO_FOUNDATIONAL_ITEMS_CONFIGURED`
  diagnostic means none were set). Items can be pinned with
  `declared_item_tiers` (`item_id=tier`). Suggest edits to the user; don't
  change their config unasked.
- **Size.** `pm_quest_authoring_preview` and `packmaster://progression`
  return the whole pack. Prefer per-item tools; for the schema alone read
  `packmaster://quest-authoring/schema`. `pm_production_chains` on an
  endgame item can hit `max_nodes`: watch `depthLimited` and lower
  `max_depth` rather than raising limits.
- **Read-only.** None of these tools write quest files. The questpack files
  are written as in the rest of this skill, then reloaded in game.
