# Boundless questpack schema (12.1)

Read from the mod's `QuestData` class (1.20.1 Forge and 1.21.1 NeoForge
builds, both 12.1). JSON is read leniently: unknown keys are ignored,
booleans may be `true` or `"true"`, numbers may be strings. Write the
canonical forms shown here; the in-game editor does.

## Contents

- [pack.json](#packjson)
- [Category](#category)
- [Sub-category](#sub-category)
- [Quest](#quest)
- [Objectives](#objectives)
- [Rewards](#rewards)
- [Status and visibility](#status-and-visibility)
- [Text](#text)
- [Commands and config](#commands-and-config)

## pack.json

`<qp>/boundless/pack.json`:

```json
{ "pack": { "pack_format": 0, "description": "My Pack quest book" }, "boundless": { "enabled": true } }
```

`enabled: false` hides the questpack unless the server forces it on with
`appliedQuestPacks` in `config/boundless-common.toml` (`disabledQuestPacks`
forces one off). An optional `pack.png` beside `boundless/` is the icon in
the editor's questpack list.

Also accepted when loading (don't write them): `<qp>/quests/` or
`<qp>/<ns>/quests/` without `data/`; sub-category folders named
`subcategories/`, `sub_category/` or `subcategory/`. Datapacks and mod jars
can ship quests at `data/<ns>/quests/` too (the built-in pack does).

## Category

`data/<ns>/quests/categories/<file>.json`. A file without `id` is skipped.

| Key | Default | Meaning |
|-----|---------|---------|
| `id` | required | What quests put in `category`. `all` is reserved (the built-in All tab). |
| `name` | id | Tab title; style codes allowed. |
| `icon` | `minecraft:book` | Item id, or a texture path containing `textures/`. |
| `order` | 0 | Tab order, ascending; ties by name. Use gaps (10, 20, 30). |
| `layout` | `list` | `"tree"` = node map using each quest's `tree_x`/`tree_y`. Anything else = list. |
| `dependency` | none | Quest id; the tab stays locked until it is claimed. Must be outside this tab. Unknown id = never locked. |
| `auto_complete` | false | Every quest in the tab claims its rewards automatically. |
| `exclude_from_all` | false | Keep this tab's quests out of the All tab. |
| `background` | none | Texture behind the tab (`ns:textures/...png`). |
| `background_tile_scale` | 0.5 | 0.1 to 2. |
| `background_darkening` / `background_darkening_opacity` | false / 0.45 | Dim the background (opacity 0 to 1). |
| `stickers` | [] | Tree decorations, see layouts.md. |
| `translations` | | `{"de_de": {"name": "..."}}` |

## Sub-category

`data/<ns>/quests/sub-category/<NN>-<file>.json`.

| Key | Default | Meaning |
|-----|---------|---------|
| `id` | required | What quests put in `sub-category`. Unique per category. |
| `category` | blank | Category id. Blank = this group applies in every tab. |
| `name` | prettified id | Header text. |
| `icon` | first quest's icon | Header icon. |
| `order` | 0 | Stored, but list order comes from the file name. Keep them in step. |
| `default_open` | true | Group starts expanded. Players' toggles are remembered. |

## Quest

`data/<ns>/quests/<category>/<NNN>-<file>.json` (any depth).

| Key | Default | Meaning |
|-----|---------|---------|
| `id` | file name | Global id across all questpacks. Use `[a-z0-9_]`; never `all`. |
| `name` | id | Title; style codes allowed. |
| `icon` | `boundless:quest_book` | Item id or texture path. |
| `description` | "" | Body; `\n` for new lines; style codes. |
| `category` | `misc` | Set it. Without a category file the quest appears only under All. |
| `sub-category` | none | Group id (`sub_category`, `subCategory` also read). |
| `dependencies` | [] | One id or a list; all must be claimed first. |
| `incompatible_dependencies` | [] | Claiming this quest locks every quest listed. Put it on both sides of a fork. |
| `lock_after_dependency` | false | Treat every dependency as incompatible: available only until those are done. |
| `optional` | false | Player may reject it. |
| `repeatable` | false | Can be restarted after claiming; one claim still satisfies dependents. |
| `auto_complete` | false | Claim rewards automatically on completion. |
| `hiddenUnderDependency` | false | List view: hidden until dependencies are claimed. |
| `type` | `collection` | `"submission"` turns every `collect` into `submit`. Prefer per-objective `submit`. |
| `completion` | none | `{"complete": [objectives]}` |
| `reward` | none | See Rewards. |
| `media` | "" | Image or GIF under `config/boundless/media/`, shown in the details panel. |
| `tree_x`, `tree_y` | -1 | Tree node centre in pixels; -1 = automatic grid. |
| `tree_origin` | false | Tree view opens centred here. One per category. |
| `tree_background` | `square` | `square`, `rounded_square`, `circle`, `diamond`. |
| `translations` | | `{"de_de": {"name": "...", "description": "..."}}` |

## Objectives

`completion.complete` is a list; every entry must be met. An entry's kind is
its first recognised key, in this order: `collect`, `submit`, `kill`,
`achieve`/`advancement`, `effect`, `observe`, `check`, `biome`, `dimension`,
`xp`, `levelup_level`, `field`. An entry with none of them is dropped
silently. A non-numeric `count` stops the whole quest loading.

| Kind | JSON | Met when |
|------|------|----------|
| Collect | `{"collect": "<item or #tag>", "count": N}` | N held at once; best count remembered; not taken. |
| Submit | `{"submit": "<item or #tag>", "count": N}` | N in inventory at claim; taken. |
| Kill | `{"kill": "<entity>", "count": N}` | N killed (exact id, no entity tags). |
| Advancement | `{"achieve": "<advancement>"}` | Advancement done. |
| Effect | `{"effect": "<mob_effect>"}` | Effect active once. |
| Observe | `{"observe": "<entity, block or item>"}` | Looked at one within 24 blocks. |
| Biome | `{"biome": "<biome>"}` | Stood in it once (exact id). |
| Dimension | `{"dimension": "<dimension>"}` | Visited once. |
| Check | `{"check": "Button text"}` | Player ticks it (read or acknowledge quests). |
| XP | `{"xp": "points" or "levels", "count": N}` | Has N; spent on claim. |
| LevelUp | `{"levelup_level": N}` | Needs the LevelUp mod. |
| Text field | `{"field": "answer", "field_text": "hint"}` | Player types the answer (case-insensitive). |

- `collect`, `submit`, `kill` take `acceptedItems` / `acceptedMobs`: counts of
  all listed ids are summed. For item groups prefer a `#tag`.
- Item data: 1.20.1 NBT `"minecraft:potion{Potion:\"minecraft:swiftness\"}"`;
  1.21+ components `"minecraft:potion[potion_contents={potion:\"minecraft:swiftness\"}]"`.
- No OR between kinds, no negation. Split alternatives into optional quests.
- Kill counts are lifetime per entity type: "kill 10 zombies" may already be
  done when the quest unlocks.

## Rewards

```json
"reward": {
  "items": [ { "item": "create:cogwheel", "count": 8 } ],
  "exp": "points",
  "count": 150,
  "commands": [ { "command": "effect give @s minecraft:speed 120 1", "title": "Speed II, 2 min", "icon": "minecraft:sugar" } ],
  "lootTables": [ { "lootTable": "minecraft:chests/simple_dungeon", "title": "Dungeon chest roll", "icon": "minecraft:chest" } ],
  "advancements": [ "mypack:quests/create_started" ],
  "toasts": [ { "title": "Chapter done", "description": "Create basics complete", "icon": "create:brass_ingot" } ]
}
```

- `exp` (`points`, `levels`, `levelup`, `levelup_levels`) with top-level
  `count` = XP amount. `count` alone does nothing.
- Item rewards: exact ids, with NBT or components; `#tags` are skipped. An
  unknown id is skipped with only a log warning.
- `commands` run as the player at permission level 4; always give a `title`.
  `functions`: `[{"function": "ns:path", "title", "icon"}]`.
- Randomness: an item entry with `acceptedItems` rolls each unit uniformly
  among the listed ids (duplicates removed, so no weighting). Weighted pools
  need a loot table. There is no "choose one" reward: model it as optional
  sibling quests with mutual `incompatible_dependencies`.
- Use the list forms; single forms (`"item"`, `"command"`) collide with the
  XP `count`.

Sizing: early quests 3 to 8 starter items or 50 to 100 XP points; mid 10 to
20 components or 250 to 500 points; late premium items; one unique item for a
tab's finale. Pay from the quest's own mod, consistently within a tab.

## Status and visibility

Per player: `INCOMPLETE` → `COMPLETED` (objectives met, dependencies claimed)
→ `REDEEMED` (claimed) or `REJECTED` (optional only). Dependencies, category
locks and `hiddenUnderDependency` all test **claimed**.

Default filters: the list hides claimed quests and shows locked ones; the
tree shows claimed and locked quests. Players can toggle both.

## Text

- `/` + letter, anywhere in `name` and `description`: `/w` aqua, `/r` red,
  `/g` green, `/b` blue, `/y` yellow, `/o` gold, `/a` gray, `/p` purple, `/l`
  bold, `/i` italic, `/e` obfuscated, `/h` pulsing highlight (toggle), `/x`
  reset.
- Descriptions also take `&0`-`&f`, `&l`, `&o`, `&n`, `&m`, `&k`, `&r`,
  `&x&R&R&G&G&B&B`, and `:name:` emoji from `config/boundless/emoji/`.
- Traps: any `/` before one of those letters is a code, and any `&` before a
  code letter in a description. Avoid `and/or`, `km/h`, `w/o`, `R&D`, `Q&A`,
  and slash-commands in text.

## Commands and config

| Command (operator) | Effect |
|--------------------|--------|
| `/boundless reload` | Reload questpacks from disk and resync. |
| `/boundless complete <id or all> [targets]` | Mark complete, no rewards. |
| `/boundless redeem <id or all> [targets]` | Complete and grant rewards. |
| `/boundless reset <id or all> [targets]` | Clear progress. |
| `/boundless questpack list`, `enable <id>`, `disable <id>` | Toggle questpacks. |

`config/boundless-common.toml`: `enableBuiltinQuestPack` (turn off when
the pack ships its own starter quests), `autoClaimQuestRewards`,
`enableQuestRejecting`, `appliedQuestPacks`, `disabledQuestPacks`. Read the
generated file for the full list and defaults of the installed version.
