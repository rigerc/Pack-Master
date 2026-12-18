# Pack Master dump layout (quest-relevant parts)

Run root: `packmaster_dumps/<pack_id>/<run_id>/`
- `manifest.json` — `pack_id`, `run_id`, `timestamp`, `mc_version`,
  `neoforge_version`, `mod_count`, `packmaster_version`, per-dataset results.
  Absent ⇒ the run did not finish or was a single-dataset dump.
- `modlist.json` — `{mc_version, mods: [{modid, version}]}`.
- `index.json` — `{datasets: [{id, path, entries, files, errors}]}`.
- `audit/audit-report.json|md` — pack audit (stale references etc.).

Ids are resource locations (`namespace:path`). Files mirror them:
`minecraft:iron_ingot` → `<ns>/<path>.json`. Every entry has a
`packmaster_meta` block (`dump_timestamp`, sometimes `category`).
Every dataset folder has an `index.json` listing its entries — read that
first; open entry files only for the ids you need.

## quest_authoring/ (start here)
| File | Content |
|---|---|
| `quest.schema.json` | JSON Schema of one quest (see quest-model.md) |
| `objective_types.json` | `{types:[{id, description, target_kind}]}` — acquire, produce, consume, visit, defeat, complete, custom |
| `reward_types.json` | item, experience, command, unlock_recipe, custom |
| `catalog.json` | `items:[{id, kind: item\|fluid, producer_count, consumer_count}]` (recipe-graph nodes only), `ingredient_tags`, `recipe_types` |
| `recipe_graph.json` | same recipe objects as `recipe_graph/` + `progression_tiers` (no indexes) |
| `validation_report.json` | `summary` counts + `diagnostics[]` with `code`: `PARTIAL_RECIPE_DATA`, `OPAQUE_RECIPE_INPUT`, `RECIPE_DEPENDENCY_CYCLE` (`cycle`), `UNCLASSIFIED_ITEM` (`item`), `NO_FOUNDATIONAL_ITEMS_CONFIGURED` |
| `index.json` | counts, `schema_version`, `quest_instances_exported` |

## recipe_graph/recipe_graph.json
Check `schema_version` (also `packmaster_meta.recipe_graph_schema`). This is
schema **2**; schema 1 dumps (older builds) lack fluids, chances, stations and
`kind`, and list one group per shaped slot with `count: 1`.
```
recipes[]: {id, type, namespace, source, completeness: complete|partial|opaque,
            inputs:  [{kind: item|fluid, alternatives:[node...], count, tag?, source_definition?}],
            outputs: [{kind: item|fluid, item: node, count, chance}],
            stations: [item...], unlocks: []}
indexes: {producers: {node: [recipe_id]}, consumers: {node: [recipe_id]}}
progression: {assignments: [...], cycles: [[node...]], unclassified_items: [node]}
```
- **Groups are AND, `alternatives` are OR.** `count` is the real amount:
  repeated slots are already merged (8 planks = one group, `count: 8`).
  `tag` / `source_definition` (`#c:ingots/zinc`) name the tag the recipe asks for.
- **Node ids**: items are plain ids; fluids are `fluid:<ns>:<id>`
  (`fluid:minecraft:water`) with counts in **millibuckets**. A fluid tag
  group lists both source and `flowing_` forms; the source form is what you
  quest on.
- **Outputs** list every product with `chance` in (0, 1]. Create crushing,
  sequenced assembly etc. have byproducts, and the same item can appear twice
  (guaranteed 1 + 75% extra). Note: the mod's `indexes.producers` includes
  recipes where the item is only a small-chance byproduct (andesite alloy is
  "produced" by precision mechanism assembly at 5%); pmq.py separates those.
- **`stations`**: items the recipe needs as machines/workstations (furnace,
  stonecutter, `create:mechanical_mixer` + `create:basin`, plus
  `create:blaze_burner` for heated recipes). Plain crafting lists none (the
  2x2 grid may suffice). Stations are AND requirements: the player must build
  them, so they are natural quest milestones.
- `completeness`: `opaque` = a custom ingredient whose item list may be
  incomplete; `partial` = something could not be resolved (empty tag, missing
  output, or no inputs at all: dyeing, fireworks, trim/book-cloning and other
  special recipes). Schema 1 also marked every shaped recipe with a blank
  slot `partial`; that is noise.
- Only nodes appearing in some recipe (or as a station) are in the graph.
- Tier assignments appear only with `[progression]` config in
  `packmaster.toml`: `foundational_items = ["minecraft:oak_log", "fluid:minecraft:water", ...]`,
  `declared_item_tiers = ["create:brass_ingot=2", ...]`. A tier derived only
  from a chance output gets `confidence: medium` and a warning.

## recipes/ (raw, very large — never glob all of it)
- `index.json` → `entries:[{id, type, namespace, output_item, output_count}]`
  (primary output only).
- `by_output/<item_ns>/<item_path>/<recipe_ns>__<recipe_path>.json` — the
  fastest way to see how one item is made. Recipe paths with `/` become
  subfolders (`create__mixing/brass_ingot.json`). Every item output is
  indexed, byproducts included.
- `by_type/<ns>_<type>/…`, `by_mod/<ns>/…`.
- Entry: `raw` (the recipe exactly as its codec writes it, i.e. datapack
  JSON: Create `heat_requirement`, `processing_time`, sequenced-assembly
  `sequence`, …), plus the normalized `normalized_inputs`, `outputs`,
  `stations`, `completeness` (same shapes as recipe_graph), and legacy
  `ingredients[].matching_items[]`, `result`, `pattern`/`key`,
  `cooking_time`, `experience`, `recipe_class`. Read `raw` to explain *how*
  in quest descriptions (heat level, step order, processing time).
- Item stacks carry `component_patch` only when the stack differs from the
  item's defaults (e.g. a named or enchanted result); match it with
  `metadata.components` in the quest.

## registries/
- `items/index.json` → `entries:[{id, namespace, path, category, by_mod_path}]`;
  `category_summary`. Categories: armor, blockitem, boat, bucket, dye, food,
  music_disc, potion, projectile, resource, spawn_egg, tool, weapon, misc…
- `items/by_mod/<ns>/<path>.json` → `display_name`, `rarity`,
  `max_stack_size`, `max_damage`, `tier` (tools), armor stats,
  `attribute_modifiers`, `is_edible`, `tags[]`.
- `blocks/` same shape: hardness, resistance, light, category (ore, stone…).
- `entities/` → `entries` with category (hostile, passive, water, misc…).
- `fluids/` → `bucket_item`, `block`, `is_source`, temperature, density.
  Registry ids are unprefixed (`minecraft:water`); the recipe graph uses
  `fluid:minecraft:water`.

## mobs/
`by_mod/<ns>/<path>.json` → `display_name`, `mob_category`, `spawn_egg`,
`default_loot_table`, `tags`; `packmaster_meta.category` ∈ boss, hostile,
neutral, peaceful. To list bosses, read `index.json` and keep entries with
`category == "boss"` (runs from before 2026-12 also have `categorized/boss/`).

## loot_tables/
`index.json` → `entries:[{id, namespace, type, pool_count}]`, types: blocks,
chests, entities, archaeology, gameplay (fishing, hero of the village…), other.
Files: `by_path/<type>/<ns>/<path>.json` →
`pools[].entries[]{type: minecraft:item|minecraft:tag|minecraft:loot_table, name, weight, functions, conditions}`.
`set_count` functions give drop ranges; `conditions` may require player kill,
silk touch, random chance. Tables can nest (`minecraft:loot_table` entries)
and entries can be `alternatives` / `group` / `sequence` with `children`.
An entity table with no pools means the drops are coded (bosses).

## villager_trades/
`by_profession/<ns>__<profession>/level_<n>.json` →
`trades[]{index, listing_class, cost_a{item,count}, cost_b, result{item,count}, max_uses, xp, price_multiplier}`.
`cost_b` is `minecraft:air` with count 0 when unused. Randomized listings
(enchanted books, maps, many modded pools) can't be resolved without a
villager: they carry only `listing_class` and `resolve_error`.

## tags/{items,blocks,entities}/
`<ns>/<path>.json` → `{tag_id, members[], member_count}` (fully resolved).

## World
- `biomes/by_mod/<ns>/<path>.json` → `climate`, `mob_spawns{category:[{entity, weight, min_count, max_count}]}`.
- `dimensions/<ns>/<path>.json` → dimension type properties.
- `worldgen/structures/index.json` → structure ids for `visit` targets (absent
  in some older runs). Entries' `raw_data` is datapack-style JSON in which
  references to other registry entries (template pools, features, biomes) are
  ids, not inlined copies; `raw_data_error` marks entries that could not be
  encoded.
- `worldgen/configured_features/` — block ids appear as
  `"Name": "<ns>:<block>"` (ores, trees, rocks), which is how pmq.py tells
  world-generated blocks from crafted ones.

## advancements/
`index.json` → `entries[{id, parent, display…, criteria_count, triggers[]}]`
(`triggers` = the distinct trigger ids of its criteria).
`<ns>/<group>/<path>.json` → `display{title, description, icon.item, frame, hidden}`,
`parent`, `criteria{name:{trigger, conditions}}`, `requirements`, `rewards`.
Every criterion has `trigger` and `conditions` (an empty object when the
trigger has none). They are the trigger instance encoded with its own codec,
in datapack form: `conditions.items[].items` is an item id, tag (`#…`) or
list; `conditions.entity` is an entity predicate, either
`[{condition:"minecraft:entity_properties", predicate:{type}}]` or the plain
predicate; `conditions.player` is a player predicate. A criterion that
couldn't be encoded keeps its `trigger` and has `conditions_error`.
Good for `complete` objectives, for turning criteria into concrete
objectives (`pmq adv`), and for borrowing an existing progression order (the
`parent` chain). Runs dumped before this was fixed may lack `trigger`; the
script then guesses from the criterion name.

## Other
`spawn_eggs`, `enchantments`, `mob_effects`, `creative_tabs` (useful for
finding a mod's "showcase" items), `data_packs`, `game_rules`.

## Live MCP
The `pm_*` tools serve the live recipe graph in the same JSON shape as
`recipe_graph` (on current builds), plus `pm_cheapest_route`. See `mcp.md`
for tools, arguments, and when to use them instead of the dump.
