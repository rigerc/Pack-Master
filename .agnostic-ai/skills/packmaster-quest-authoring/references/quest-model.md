# Target-agnostic quest model

Source of truth: `datasets/quest_authoring/quest.schema.json` in the run
(also MCP resource `packmaster://quest-authoring/schema`). If the dumped
schema's `schema_version` is not 1 or its fields differ from below, follow
the dumped schema and tell the user this reference is out of date.

## One quest (schema v1)
```json
{
  "schema_version": 1,
  "id": "mypack:create/brass",
  "title": "Brass Age",
  "description": "Mix copper and zinc in a Mechanical Mixer over a heated Basin.",
  "completion": "all",
  "objectives": [
    {"id": "zinc", "type": "acquire", "target": {"kind": "item", "id": "create:zinc_ingot"}, "count": 4},
    {"id": "brass", "type": "produce", "target": {"kind": "item", "id": "create:brass_ingot"}, "count": 8,
     "depends_on": ["zinc"]}
  ],
  "rewards": [
    {"type": "item", "target": {"kind": "item", "id": "create:electron_tube"}, "count": 2},
    {"type": "experience", "count": 100}
  ],
  "metadata": {"prerequisites": ["mypack:create/andesite_alloy"], "tier": 2}
}
```
- Required: `schema_version`, `id`, `objectives`. Top level allows only
  `schema_version, id, title, description, completion, objectives, rewards, metadata`.
- Objective required: `id` (unique in the quest), `type`, `target{kind,id}`.
  `count` ≥ 1. `depends_on` = objective ids in the same quest.
- Reward required: `type`. `target`/`count` as relevant. `experience` uses
  `count` for points; `command` puts the command in `target.id` with
  `kind: "command"`.
- `completion`: `all` (default) or `any`.

## Conventions this skill adds (all inside `metadata`, so schema-valid)
| Key | Where | Meaning |
|---|---|---|
| `prerequisites` | quest | quest ids that must be complete first |
| `tier` | quest | integer progression tier (0 = start) |
| `optional` | quest | side quest; not on the critical path |
| `sources` | objective | how the target is obtained (recipe ids, loot table ids, trade) — filled from `pmq item` |
| `consumed` | objective | true if a downstream system should take the items |
| `assumptions` | quest/objective | free-text list of things not backed by the dump |
| `nbt` / `components` | objective/reward | data components needed for an exact match (copy the dump's `component_patch`) |
| `stations` | objective | machines the player needs for it (from `pmq chain`), for descriptions and converters |
| `action` | `custom` objective | what to do to the target: `breed`, `tame`, `place`, `use`, `brew`, `summon`, `cure`, … (from the advancement trigger) |
| `trigger` / `source_criterion` | objective | the advancement trigger and criterion an objective came from (`pmq adv --draft`) |
| `extra_conditions` | objective | criterion conditions the objective can't express (killing blow, distance, held item) |
| `source_advancement` | quest | the advancement a drafted quest came from |

## Target kinds
`item`, `item_tag`, `entity`, `entity_tag`, `dimension`, `biome`,
`structure`, `advancement`, `recipe`, `fluid`, `block`, `loot_table`,
`location`, `command`, `number`, `custom`.
Fluid targets use the fluid registry id (`create:honey`); the recipe-graph
form `fluid:create:honey` is also accepted. Fluid counts are millibuckets.
`block` is for placing or interacting with a block (`custom` objective with
`action: place`). `loot_table` is for random rewards:
`{"type": "custom", "target": {"kind": "loot_table", "id": "minecraft:chests/simple_dungeon"}, "count": 1}`.
`pmq validate` checks existence for every kind it can resolve from the dump
(item, item_tag, entity, entity_tag, dimension, biome, structure,
advancement, recipe, fluid, block, loot_table) and passes the rest through.

## Questline file (what `pmq validate` reads)
```json
{
  "schema_version": 1,
  "id": "mypack:create",
  "title": "Create: From Cogs to Trains",
  "metadata": {"pack_id": "26805dfbb06a", "run_id": "20261216_023329", "target_system": null},
  "quests": [ <quest>, <quest>, ... ]
}
```
A bare quest array, or a single quest object, is also accepted. Record the
`pack_id`/`run_id` the draft was validated against.

## Converting to a concrete quest system (only when asked)

General procedure:
1. Get a real example of the target format from the user's pack (an
   exported chapter/quest file) or the mod's current docs. Formats change
   between versions; match the example, not memory.
2. Map 1:1 where possible (table below). Preserve quest order, prerequisites,
   counts, titles, descriptions.
3. Generate any ids the target needs (e.g. FTB Quests' 16-hex ids)
   deterministically from the agnostic id (e.g. hash), so re-conversion is
   stable.
4. List every lossy mapping in your reply.

| Agnostic | Advancements (datapack) | FTB Quests | Heracles / Odyssey | Better Questing |
|---|---|---|---|---|
| acquire item | `inventory_changed` | `item` task | item task | `retrieval` |
| acquire item_tag | `inventory_changed` with `items: "#tag"` | `item` task w/ tag filter item | item task with tag | `retrieval` w/ ore-dict/tag |
| produce item | `recipe_crafted` (crafting only) or approximate with `inventory_changed` | `item` task (no craft-only) — note loss | item/craft task if available | `crafting` |
| consume item | not expressible — use a function reward to clear | `item` task with `consume_items` | item task, consume flag | `retrieval` with consume |
| defeat entity | `player_killed_entity` | `kill` task | kill-entity task | `hunt` |
| visit dimension | `changed_dimension` | `dimension` task | dimension/location task | `location` |
| visit biome / structure | `location` with predicate | `biome` / `structure` task | biome / structure task | `location` |
| complete advancement | no direct trigger — chain via `parent` or check in a function | `advancement` task | advancement task | `advancement` |
| custom with `action` | the matching trigger (`bred_animals`, `tame_animal`, `placed_block`, `brewed_potion`…) | `stat` / `checkmark` | per mod | per case |
| custom | custom trigger or function | `checkmark` / `stat` / custom | custom | per case |
| reward item | `loot` (via a loot table) | `item` reward | item reward | `item` |
| reward loot_table | `loot` | `loot` / `random` reward (reward table) | loot table reward | command `/loot give` |
| reward experience | `experience` | `xp` reward | xp reward | `xp` |
| reward command | `function` | `command` reward | command reward | `command` |
| unlock_recipe | `recipes` | command `/recipe give` | command | command |
| `completion: any` | `requirements: [[a, b]]` | quest `optional`/task logic | per mod | `logic: OR` |
| prerequisites | `parent` (single!) — extra prereqs need criteria | `dependencies` | dependencies | `preRequisites` |

Names in the table are the concepts to look for in the target format, not
guaranteed literal keys — confirm with step 1.

KubeJS / CraftTweaker / scripted systems: emit the agnostic JSON as data and
generate script code that reads it, rather than hand-expanding each quest.
