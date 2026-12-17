# List and tree layouts in depth

How Boundless 12.1 draws a tab, read from `QuestListWidget` and
`QuestTreeWidget`, plus patterns and two complete examples.

## Contents

- [List view](#list-view)
- [Tree view](#tree-view)
- [Tree patterns](#tree-patterns)
- [Example: a list tab](#example-a-list-tab)
- [Example: a tree tab](#example-a-tree-tab)
- [Converting between layouts](#converting-between-layouts)

## List view

Row building, in order:

1. Take the tab's quests sorted by **source path** (the file path below
   `quests/`, lower-cased). The quest `id` and `name` play no part.
2. Drop quests that are hidden (`hiddenUnderDependency` with unclaimed
   dependencies), filtered (claimed quests are hidden by default; locked are
   shown) or not matching the search box.
3. List every quest **without** a sub-category first.
4. Then one header per sub-category, ordered by category id, then by the
   sub-category's **file path**, then name. Under each open header, its
   quests in path order. A header with no visible quests is not drawn.
5. Quests whose sub-category has no file get an automatic header after the
   others (name = id with `_`/`-` turned to spaces and capitalised, icon =
   the first quest's icon, open).

Consequences:

- File names are the ordering tool. Quests: `010-`, `020-`, ... with gaps
  (three digits leave room for 99 quests at step 10). Sub-categories:
  `01-`, `02-`, ... always the same width.
- Putting quests in sub-folders (`create/basics/010-wrench.json`) works; the
  folder becomes part of the sort key.
- Ungrouped quests sit above all groups. Use that for a tab's one or two
  intro quests and put everything else in groups, or group everything.
- `default_open: false` groups start collapsed; each player's open/closed
  state is remembered for the session.
- `hiddenUnderDependency` keeps spoilers out of the list. Don't hide a whole
  tab's content this way; players then see an empty list and think the tab
  is broken.

Good list structure:

- 3 to 8 groups per tab, 4 to 12 quests per group.
- Group by stage (Basics, Power, Automation, Endgame) rather than by item
  type, so reading top to bottom is the progression.
- Within a group, the dependency order and the file order agree: a quest is
  never listed above the quest it depends on.

## Tree view

Geometry:

- Coordinates are pixels at zoom 1, with +x right and +y **down**. A node is
  32 x 32, centred on (`tree_x`, `tree_y`). Its shape is `tree_background`.
- Quests with `tree_x` or `tree_y` at -1 are placed by index `i` in the
  tab's path order: x = (i mod 4 − 2) × 48, y = (i div 4) × 48. Each axis
  falls back separately, so set both.
- Zoom ranges from 0.15 to 2. The view opens at zoom 1, centred on the
  `tree_origin` quest (pan = minus its coordinates), or on (0, 0) without
  one. After that it remembers the player's pan and zoom per tab.
- Connectors come from `dependencies` between quests on the map and are
  routed automatically. A dependency on a quest in another tab
  draws no line; mention it in the description.
- Shown by default: claimed and locked quests (players can toggle both).
  `hiddenUnderDependency` has no effect here.
- `stickers` on the category draw in the same coordinate space:
  - `{"type": "text", "value": "Power", "x": -16, "y": -44, "scale": 1.0}`:
    text with its top-left at (x, y). Style codes work. Scale 0.75 to 1.5.
  - `{"type": "icon", "value": "create:cogwheel", "x": 0, "y": 0, "scale": 1.0}`:
    a 16 px item icon centred on (x, y).
- Sub-category headers are not drawn; quests keep their `sub-category` for
  the All tab and for switching back to a list.

Spacing that reads well at zoom 1: 64 px between columns, 48 px between rows,
an extra 24 px between bands so a label fits. Keep a tab within about 12
columns by 10 rows; wider maps need panning to make sense.

## Tree patterns

Column = dependency depth inside the tab (entry quests in column 0). Row =
which line of progression.

```
Spine (one line):      A ── B ── C ── D

Fan-out (one unlocks   A ──┬── B
several):                  ├── C
                           └── D

Merge (needs several): A ──┐
                       B ──┼── D
                       C ──┘

Parallel lines in      Basics:   A ── B ── C
bands, joined by a     Power:    D ── E ──┐
milestone:                                ├── M (diamond)
                       Logistics: F ── G ─┘
```

- **Entry quest at the left**, `tree_origin` on it. If the tab has several
  entry quests, put the origin on the one a newcomer should start with.
- **One band per stage or sub-category**, top to bottom in play order, each
  labelled with a text sticker just above its first row.
- **Keep spines straight**: a quest sits on its dependency's row when it can.
  Branches take the nearest free row.
- **Milestones** (quests several lines merge into) get `diamond`; optional
  side quests `circle`; ordinary quests `square` or `rounded_square`.
- **Avoid long back-links**: a dependency on a quest far to the left and in
  another band makes a long connector across the map. Move one of them, or
  drop the dependency if the tab lock or another dependency already implies
  it.
- Don't make every quest depend on the previous one in the tab: trees exist
  to show parallel options.

`scripts/tree_layout.py` implements the column / band / straight-spine rules;
hand-tune the result (milestone positions, shapes, extra stickers).

## Example: a list tab

```
data/mypack/quests/
  categories/getting_started.json
  sub-category/01-first_day.json
  sub-category/02-tools.json
  getting_started/010-welcome.json
  getting_started/020-wood.json
  getting_started/030-crafting_table.json
  getting_started/040-stone_tools.json
```

`categories/getting_started.json`:

```json
{ "id": "getting_started", "name": "/gGetting Started", "icon": "minecraft:oak_sapling", "order": 0, "auto_complete": true }
```

`sub-category/01-first_day.json` and `02-tools.json`:

```json
{ "id": "first_day", "category": "getting_started", "name": "First Day", "icon": "minecraft:oak_log", "order": 1, "default_open": true }
```
```json
{ "id": "tools", "category": "getting_started", "name": "Tools", "icon": "minecraft:stone_pickaxe", "order": 2, "default_open": true }
```

`getting_started/010-welcome.json` (ungrouped intro, listed first):

```json
{
  "id": "gs_welcome",
  "name": "Welcome",
  "icon": "minecraft:book",
  "description": "This book walks you through the pack. Quests in this tab claim their rewards automatically; in other tabs press /oClaim/x to unlock what comes next.",
  "category": "getting_started",
  "completion": { "complete": [ { "check": "Let's go" } ] },
  "reward": { "items": [ { "item": "minecraft:bread", "count": 8 } ] }
}
```

`getting_started/020-wood.json`:

```json
{
  "id": "gs_wood",
  "name": "Punch a Tree",
  "icon": "minecraft:oak_log",
  "description": "Every tool starts with wood. Any log counts.",
  "category": "getting_started",
  "sub-category": "first_day",
  "dependencies": ["gs_welcome"],
  "completion": { "complete": [ { "collect": "#minecraft:logs", "count": 8 } ] },
  "reward": { "items": [ { "item": "minecraft:apple", "count": 4 } ], "exp": "points", "count": 25 }
}
```

`030-crafting_table.json` (group `first_day`, depends on `gs_wood`) and
`040-stone_tools.json` (group `tools`, depends on `gs_crafting_table`)
follow the same shape. Resulting list:

```
Welcome
[-] First Day
      Punch a Tree
      Crafting Table
[-] Tools
      Stone Tools
```

## Example: a tree tab

Same quest files, category switched to a tree, coordinates added:

```json
{
  "id": "create",
  "name": "/oCreate",
  "icon": "create:cogwheel",
  "order": 10,
  "layout": "tree",
  "dependency": "gs_stone_tools",
  "stickers": [
    { "type": "text", "value": "/lBasics", "x": -16, "y": -44, "scale": 1.0 },
    { "type": "text", "value": "/lPower", "x": -16, "y": 76, "scale": 1.0 }
  ]
}
```

| Quest | Depends on | Column | Row (band) | `tree_x`, `tree_y` | Shape |
|-------|------------|--------|------------|--------------------|-------|
| `create_wrench` (origin) | | 0 | 0 (Basics) | 0, 0 | square |
| `create_andesite_alloy` | wrench | 1 | 0 (Basics) | 64, 0 | square |
| `create_shaft` | andesite_alloy | 2 | 0 (Basics) | 128, 0 | square |
| `create_cogwheel` | andesite_alloy | 2 | 1 (Basics) | 128, 48 | square |
| `create_water_wheel` | shaft | 3 | 0 (Power) | 192, 120 | square |
| `create_windmill` | shaft | 3 | 1 (Power) | 192, 168 | circle (optional) |
| `create_mechanical_press` | cogwheel, water_wheel | 4 | 0 (Power) | 256, 120 | diamond |

Basics uses two rows (y = 0 and 48). The next band starts two rows plus the
24 px label gap further down: 0 + 2 × 48 + 24 = 120. Each band label sits
44 px above its band's first row (−44 for Basics, 120 − 44 = 76 for Power).
The entry quest:

```json
{
  "id": "create_wrench",
  "name": "Wrench",
  "icon": "create:wrench",
  "description": "The wrench rotates and picks up /oCreate/x blocks. Craft one before anything else.",
  "category": "create",
  "sub-category": "basics",
  "completion": { "complete": [ { "collect": "create:wrench", "count": 1 } ] },
  "reward": { "items": [ { "item": "create:andesite_alloy", "count": 8 } ] },
  "tree_x": 0,
  "tree_y": 0,
  "tree_origin": true
}
```

## Converting between layouts

- **List → tree**: set `"layout": "tree"`, keep `sub-category` on quests, run
  `tree_layout.py <qp> --category <id> --dry-run`, then without `--dry-run`.
  It writes `tree_x`/`tree_y`, one `tree_origin`, and a text sticker per
  sub-category band (earlier labels with the same text are replaced, other
  stickers kept; `--no-labels` writes none). Re-running with `--keep` after
  hand edits places only new quests and leaves coordinates and stickers
  alone.
- **Tree → list**: set `"layout": "list"` (or remove it). Coordinates and
  stickers are ignored in a list and can stay. Check the file numbering: a
  tree never needed it, a list depends on it.
- The in-game editor can also move nodes by drag in tree mode and writes the
  same keys; copy those files back into your source of truth afterwards.
