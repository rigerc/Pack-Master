---
name: boundless-quests
description: >-
  Create quests for the Boundless: Quests Minecraft mod (ReviloDev,
  `boundless-quests`, mod id `boundless`) as JSON questpacks under
  config/boundless/questpacks/: categories laid out as a list (with
  collapsible sub-categories and numbered file order) or as a tree (tree_x /
  tree_y node maps, tree_origin, node shapes, stickers), quests with
  dependencies, objectives and rewards. Use this skill whenever the user wants
  to write, add, lay out, reorganize or check Boundless quests, questpacks,
  quest lists, quest trees or quest maps, mentions config/boundless or
  /boundless commands, or asks for "quests" in a pack that runs Boundless
  rather than FTB Quests or Questlog. When Pack Master's MCP tools (pm_status,
  pm_recipe_producers, pm_production_chains, pm_progression_tier, ...) are
  available, uses them for verified item ids, quest order and tiers.
---

# Boundless quest creation: lists and trees

Boundless: Quests reads plain JSON. A **questpack** holds **categories**
(tabs), optional **sub-categories** (collapsible groups) and **quests**. Each
category is shown either as a **list** (the default) or as a **tree**
(`"layout": "tree"`, a pannable node map). Quest files are the same in both:
the layout only changes how a tab is drawn, plus a few tree-only keys.

Checked against the mod's own classes, version 12.1. The
`1.20.1-forge-12.1` build (Forge, also listed for 1.20.2 to 1.20.6) and the
`1.21.1-neo-12.1` build (NeoForge) read the same keys. They differ in one
place: item data syntax. 1.20.1 uses NBT (`"minecraft:potion{Potion:\"minecraft:swiftness\"}"`);
1.21+ uses components (`"minecraft:potion[potion_contents={potion:\"minecraft:swiftness\"}]"`).

## Files

```
<game>/config/boundless/questpacks/<qp>/
  boundless/pack.json                      {"pack":{"pack_format":0,"description":"..."},"boundless":{"enabled":true}}
  data/<ns>/quests/
    categories/<cat>.json                  one per tab
    sub-category/<NN>-<sub>.json           list groups, zero-padded prefix
    <cat>/<NNN>-<quest>.json               quests, any folder depth
```

- `<game>` is the instance folder (for a packwiz pack, the folder holding
  `pack.toml`). Use the pack id for `<qp>` and `<ns>` unless told otherwise.
- The mod must be on client and server. The server loads questpacks and syncs
  them; reload with `/boundless reload` (operator), no restart.
- Files named `example.json` / `_example.json` are ignored. Every other
  `.json` under `quests/`, outside `categories/` and the sub-category folder,
  is a quest.
- Don't ship runtime folders: `config/boundless/backups/`, `quest_state/`,
  `pins/`, `exports/`.
- **Quest ids are global** across all questpacks and the built-in vanilla
  pack (category `minecraft`, ids such as `getting_started`, `stone_age`,
  `iron_age`, `the_nether`). A pack with its own starter tab should set
  `enableBuiltinQuestPack = false` in `config/boundless-common.toml`.

Full key tables, objectives, rewards and text codes:
[references/schema.md](references/schema.md). List and tree layout in depth,
with complete worked examples: [references/layouts.md](references/layouts.md).
Pack Master's MCP tools (live ids, recipes, production chains, tiers) and how
to turn their output into Boundless quests:
[references/packmaster-mcp.md](references/packmaster-mcp.md).

## Choosing list or tree

| Use a **list** when | Use a **tree** when |
|---------------------|---------------------|
| The tab is a tutorial or a long checklist | The tab is a progression map with branches and merges |
| It has many quests (30+) that group naturally | It has roughly 8 to 40 quests |
| Players should read it top to bottom | Players should see what each quest unlocks |
| You want collapsible sections (sub-categories) | You want spatial structure (columns, bands, stickers) |

A tab can switch at any time by changing `layout`; keep `sub-category` on
quests either way (the All tab and a later switch back to list use it).
Mixing is normal: a list "Getting Started" tab next to tree tabs per mod.

## Lists

- **Order is the file path**, not a key. Name quest files `010-`, `020-`,
  `030-`... in progression order, leaving gaps for inserts. Sort is
  case-insensitive on the path below `quests/`, so subfolders sort as part of
  the path.
- **Sub-categories**: a quest joins one with `"sub-category": "<id>"`. Quests
  without one are listed first, then each group in **sub-category file-name
  order** (the `order` key is stored but the list sorts by file). Prefix
  sub-category files with a zero-padded number (`01-`, `02-`... `10-`; an
  unpadded `10-` sorts before `2-`) and keep `order` matching.
- A sub-category file: `{"id": "basics", "category": "create", "name":
  "Basics", "icon": "create:andesite_alloy", "order": 1, "default_open":
  true}`. A blank `category` applies the group to every tab. A quest that
  names a missing sub-category still gets a header (prettified id, the first
  quest's icon), so a typo silently makes a new group: check ids.
- `default_open: false` collapses a group until the player opens it; use it
  for optional side content, not for the main path.
- `hiddenUnderDependency: true` hides an incomplete quest in the list until
  its dependencies are claimed. List only; the tree view ignores it.

## Trees

- Set `"layout": "tree"` on the category. Each quest gets `tree_x` and
  `tree_y`: the node's **centre** in pixels. Nodes are 32 px (drawn from x-16
  to x+16). Spacing of 48 to 64 px between centres reads well; under 40 px
  nodes touch.
- A quest without coordinates (`-1`, the default) goes into an automatic
  4-wide grid at 48 px spacing, by its position in the file order: fine for a
  first look, never for a finished tab. Give every quest coordinates.
- Connectors are drawn from `dependencies`, routed automatically. Lay the
  map out so they flow one way: progression **left to right** (column = how
  deep the quest sits in the dependency chain), parallel lines on separate
  rows.
- Mark exactly one quest per tree category `"tree_origin": true`: the view
  opens centred on it (usually the entry quest). Without one it centres on
  (0, 0). The game remembers each player's pan and zoom per tab afterwards.
- `"tree_background"`: node shape, `square` (default), `rounded_square`,
  `circle` or `diamond`. Use shapes for meaning and keep it consistent, for
  example `diamond` for milestones, `circle` for optional quests.
- **Sub-categories are not drawn in a tree.** Show regions with category
  `stickers` instead: `{"type": "text", "value": "Basics", "x": -16, "y":
  -40, "scale": 1.0}` (text drawn from its top-left) or `{"type": "icon",
  "value": "create:cogwheel", "x": 0, "y": 0, "scale": 1.0}` (16 px item
  icon centred on the point). Stickers share the node coordinate space.
- The tree's filter shows locked quests by default (players can hide them);
  there is no per-quest hide in tree view.
- `scripts/tree_layout.py <questpack> --category <id>` computes coordinates
  from the dependencies: one column per dependency depth, one labelled band
  per sub-category, origin on the first entry quest. Run it with `--dry-run`
  first; `--keep` leaves hand-placed nodes alone.

## Quest essentials

```json
{
  "id": "andesite_alloy",
  "name": "Andesite Alloy",
  "icon": "create:andesite_alloy",
  "description": "The backbone of early /oCreate/x. Mix andesite and iron nuggets in a crafting table.",
  "category": "create",
  "sub-category": "basics",
  "dependencies": ["wrench"],
  "completion": { "complete": [ { "collect": "create:andesite_alloy", "count": 16 } ] },
  "reward": { "items": [ { "item": "create:shaft", "count": 16 } ], "exp": "points", "count": 100 },
  "tree_x": 64, "tree_y": 0
}
```

- `dependencies`: quest ids that must all be **claimed** (not just
  completed) first. With auto-claim off, players must press Claim to
  progress: say so in the first quest or set `auto_complete` on tutorial
  tabs. An unknown id locks the quest forever.
- Category `"dependency": "<quest id>"` locks a whole tab until that quest is
  claimed. It must point at a quest **outside** that tab.
- `completion.complete` is a list of objectives, all required: `collect`
  (detected, not taken), `submit` (taken on claim), `kill`, `achieve`,
  `effect`, `observe`, `biome`, `dimension`, `check`, `xp`, `field`. No
  objectives = completes as soon as dependencies are claimed; use that only on
  purpose.
- `reward`: `items` list, `exp` + top-level `count` (the XP amount; `count`
  does nothing without `exp`), `commands`, `lootTables`, `advancements`,
  `toasts`. Item tags are not valid rewards.
- Forks: `incompatible_dependencies` on both sides makes a "pick one" choice;
  `optional: true` makes a quest rejectable. Never make a required quest
  depend on an optional one.
- **Text style codes are `/` + a letter** in names and descriptions (`/o`
  gold, `/g` green, `/l` bold, `/x` reset, ...); descriptions also take `&`
  codes. So `and/or`, `km/h`, `R&D` and `/boundless reload` corrupt text:
  write `and or`, `R and D`, and mention commands without the slash.

## Workflow

1. **Inventory.** Find the instance folder, check that Boundless is
   installed (`mods/boundless-*.jar`, or a `.pw.toml` for packwiz), its
   loader and version, and any questpacks already in
   `config/boundless/questpacks/`. Read existing categories before adding to
   them; reuse their numbering and namespace.
2. **Get real IDs.** Never guess item, entity, biome, dimension or
   advancement ids; a wrong reward id is skipped with no visible sign. Best
   source first:
   - **Pack Master MCP** (look for a tool ending in `pm_status`; the prefix
     depends on how the server was registered). With a world loaded,
     `pm_recipe_producers` / `pm_recipe_consumers` confirm an item id and
     show how it is made and used. Read
     [references/packmaster-mcp.md](references/packmaster-mcp.md) first.
   - **Pack Master dumps** (any version, no MCP needed): `/pm dump all` writes
     every registry under `packmaster_dumps/<pack>/<run>/datasets/`
     (`registries/items`, `registries/entities`, `biomes`, `dimensions`,
     `advancements`, `recipes`) and `/pm search <text>` finds an id by name.
     Entities, biomes, dimensions and advancements come from here even when
     the MCP is available, since its recipe graph doesn't hold them.
   - The mod jars (`assets/<ns>/lang/en_us.json`, `data/<ns>/advancements/`)
     or JEI/EMI in game.
3. **Plan the tab.** Pick list or tree per category (table above). Order the
   quests by how the mod is actually played: a mod's own advancement tree is
   a good default order. With the Pack Master MCP, build the order from the
   game itself: `pm_production_chains` on the tab's goal item gives the
   steps and their dependencies, and `pm_progression_tier` gives each step a
   tier for list groups, tree columns and reward size (details in
   packmaster-mcp.md). One entry quest per tab with no dependencies;
   several lines that run in parallel; no quest for every crafting step.
   For more than a handful of quests, show the user the plan (name,
   objective, reward, dependencies, list position or tree column) before
   writing files.
4. **Write files.** Categories first, then sub-categories, then quests with
   numbered file names. For trees, write quests without coordinates, then run
   `tree_layout.py`, then adjust by hand where a hand layout reads better.
5. **Check.** `scripts/check_book.py <questpack dir>`: JSON, ids, missing
   dependencies, cycles, unreachable quests, tab entry quests, category locks
   inside their own tab, sub-category file order and padding, style-code
   traps, tree origin count and overlapping nodes. Fix every error.
6. **Test in game.** `/boundless reload`, then `/boundless complete <id>`,
   `/boundless redeem <id>`, `/boundless reset <id|all>` to walk the book. Open
   each tree tab and check that it opens on the origin and connectors read
   cleanly. The in-game editor (operators) writes the same files and drops
   keys it doesn't know; copy editor changes back before the next bulk edit.
   With MC-MCP connected, `screenshot` shows what an open tab really looks
   like; `run_command` can run these commands only if the user has enabled
   MC-MCP actions and commands, otherwise give them the commands to type.

## Checklist

- [ ] Every JSON parses; every category and sub-category has an `id`; quest
      ids unique, `[a-z0-9_]`, not reusing built-in ids by accident.
- [ ] Every quest has a `category` with a category file, and a real
      sub-category id if it names one.
- [ ] Every tab has an entry quest; no cycles; every quest reachable; no
      category `dependency` inside its own tab.
- [ ] List tabs: numbered quest files, zero-padded sub-category files, `order`
      matching the file order.
- [ ] Tree tabs: `"layout": "tree"`, coordinates on every quest, one
      `tree_origin`, no overlapping nodes, stickers labelling the regions.
- [ ] Objectives on every quest (or a deliberate `check` quest), a
      description that explains why, rewards with verified ids (Pack Master
      MCP or dumps when available, and say which ids could not be verified).
- [ ] `check_book.py` clean; tested with `/boundless reload`.
