# Pack Master

A Minecraft NeoForge mod targeting 1.21.1 / Java 21 that dumps, analyzes, compares, audits, and exports game data. Designed as a swiss army knife for modpack developers.

Pack Master extracts every item, block, entity, recipe, loot table, advancement, biome, and more from your modpack into organized, query-friendly JSON. Then it lets you search across datasets, compare dump runs to track changes, analyze recipe chains and mod contributions, audit pack-authored config files for stale references, and export to CSV or scripting formats.

## Features

### Data Dumping (29 Datasets)
Dump any or all game data to structured JSON with a single command. Output is deterministic (sorted keys), atomic (crash-safe writes with `fsync` before rename), and organized by mod namespace, category, type, and more. Dumpers that touch non-thread-safe server state (recipes, loot tables, advancements, tags, biomes, worldgen) capture their data on the server main thread while the rest run in a parallel work-stealing pool; large registry datasets (items, blocks, sounds, entities) split their entries across that pool. Each entry is written once under `by_mod/`; its category is recorded in `index.json`.

### Progress and cancel
While a dump or audit runs, the player who started it sees a boss bar with the percentage and the dataset being written (only that player sees it; the action bar or chat lines at every 10% are configurable). Automatic world-load dumps and audits show the same display to every online operator and the singleplayer host, including players who join while the run is going, send them a chat line when the run ends, and log their progress. The console and RCON get a chat line at every 10%. `/pm status` shows what is running, its progress and an estimate of the time left. `/pm dump cancel` and `/pm audit cancel` stop a run at the next safe point. A cancelled dump keeps the files written so far and marks its run folder with `"cancelled": true` and `datasets_not_run` in `manifest.json`; it writes no `checksums.json` or audit report. Only one dump and one audit run at a time.

### Comparison & Diff
Compare two dump runs to see what changed when you update a mod. Field-level diffs show exactly which properties changed on each item/block/entity.

### Analysis & Queries
Built-in queries answer common modpack development questions:
- "What recipes produce this item?"
- "Which items have no recipe?"
- "What mods contribute the most content?"
- "Which enchantments conflict?"
- "What tags does this item belong to?"

### Search
Search across all items, blocks, and entities by name or ID with glob and regex support.

### Export
Export dataset indexes to CSV/TSV for spreadsheet analysis, generate markdown summary reports, or create starter KubeJS/CraftTweaker scripts for orphan items and duplicate recipes.

### Recipe graph and progression
Pack Master exports a normalized recipe graph with AND/OR ingredient groups, alternatives, tags, outputs, producer/consumer indexes, bounded dependency traversal, and cycle diagnostics. Progression tiers are explainable and conservative: configured foundational items seed inference, explicit item tiers override derived values, and unresolved items remain unclassified.

### JEI integration
When JEI is installed, an optional client-only category exposes recipe dependencies and inferred progression tiers. JEI is not required on dedicated servers.

### MCP integration (MC-MCP)
MC-MCP is bundled in this jar and is the only network transport. Its original profiling, world inspection, chat bridge, ghost builder, and optional action tools are retained for both the client/integrated server and dedicated server. Pack Master adds read-only pm_* tools, resources, and prompts for datasets, recipes, progression, and quest authoring. No Pack Master REST server or second listener is started.

- Client/singleplayer: http://127.0.0.1:47860/mcp
- Dedicated server: http://127.0.0.1:47870/mcp (bearer token generated in config/mcmcp-common.toml)
- Actions remain disabled by default; configure [features] actions = true to enable the existing MC-MCP action group. actionsCommands separately gates arbitrary command execution.
- Pack Master tools: `pm_status`, `pm_datasets`, `pm_recipe_graph_summary`, `pm_recipe_producers` / `pm_recipe_consumers` (item, `fluid:<id>` or `#tag`; byproducts separated), `pm_recipe_dependencies` (with hop depths), `pm_cheapest_route` (costed route with crafts, base materials and every machine needed), `pm_production_chains` (cost-ordered, capped branches), `pm_progression_tier` (falls back to route depth when no tiers are configured), `pm_quest_authoring_preview`. Recipe results use the same JSON shape as the `recipe_graph` dataset.
- Press G or run /ghost gui for the original MC-MCP ghost builder. Its new Pack Master button opens Overview, Recipe Explorer, Progression, and Quest Authoring sections.
- architect/README.md documents the optional Python environment needed for LLM-backed ghost generation.

### Lag Diagnostics
Built-in server tick profiling, chunk scanning, and lag spike monitoring (requires dev mode).

### Pack Auditing
Built-in auditors cross-check pack-authored config files and mod metadata against live game state:
- `mod_versions` — flags mods with missing or placeholder version metadata (general-purpose)
- `skill_gates`, `treasure_bags`, `armor_sets`, `item_tags`, `tooltip_sync`, `legacy_content` — pack-specific auditors that self-declare applicability and are automatically skipped on packs that don't use those config files

`/pm audit run --dry-run` runs every auditor without writing a report. `/pm audit diff` compares the last two audit runs. Cached indexes invalidate on `/reload` so analysis, search, and audit results stay accurate after datapack changes.

---

## Installation

1. Install [NeoForge](https://neoforged.net/) for Minecraft 1.21.1 (21.1.x)
2. Place `packmaster-1.0.1+neoforge-1.21.1.jar` in your `mods/` folder
3. Optionally install JEI for the progression recipe category
4. Start the server or singleplayer world
5. Use `/pm` or `/packmaster` commands (requires OP level 2); connect MCP clients to the MC-MCP endpoint above

---

## Commands

All commands require operator permission level 2. `/pm` is a shorthand alias for `/packmaster`.

### Dumping

| Command | Description |
|---------|-------------|
| `/pm dump all` | Dump all datasets |
| `/pm dump all --dry-run` | Count entries without writing files |
| `/pm dump <dataset>` | Dump a single dataset |
| `/pm dump <dataset> --filter namespace=minecraft` | Dump with filters |
| `/pm dump <dataset> --id minecraft:diamond_sword` | Dump a single entry |
| `/pm dump <dataset> --output path/to/dir` | Custom output directory |
| `/pm dump cancel` | Stop the running dump; files written so far stay, marked cancelled |
| `/pm dump prune [--dry-run]` | Delete runs beyond `keep_runs` and unfinished runs (keeps `.keep` runs and the newest); a successful dump also prunes automatically |
| `/pm status` | Show the running dump or audit (progress, time left) and the last finished ones |
| `/pm list datasets` | List all available datasets |
| `/pm describe <dataset>` | Show dataset description and filters |

### Comparison

| Command | Description |
|---------|-------------|
| `/pm diff latest` | Compare the two most recent dump runs |
| `/pm diff latest --dataset registries/items` | Compare a specific dataset |
| `/pm diff <runA> <runB>` | Compare two specific runs by ID |
| `/pm diff <runA> <runB> --namespace minecraft` | Filter diff by namespace |
| `/pm runs list` | List all available dump runs |

### Analysis

| Command | Description |
|---------|-------------|
| `/pm analyze recipes-for <item_id>` | Find recipes that produce an item |
| `/pm analyze recipes-using <item_id>` | Find recipes that use an item as ingredient |
| `/pm analyze orphan-items` | Items with no recipe producing them |
| `/pm analyze orphan-items --namespace modid` | Filter by mod namespace |
| `/pm analyze orphan-entities` | Summonable entities without spawn eggs |
| `/pm analyze mod-stats` | Content contribution per mod |
| `/pm analyze mod-stats --sort items` | Sort by items/blocks/entities/recipes/total |
| `/pm analyze duplicate-recipes` | Items with multiple recipes |
| `/pm analyze enchantment-conflicts` | Incompatible enchantment pairs |
| `/pm analyze tag-membership <id> <type>` | Tags for an item/block/entity |

### Search

| Command | Description |
|---------|-------------|
| `/pm search diamond` | Search all datasets for "diamond" |
| `/pm search "minecraft:*sword"` | Glob pattern search |
| `/pm search --regex "diamond\|emerald"` | Regex search |

### Export

| Command | Description |
|---------|-------------|
| `/pm export csv <dataset>` | Export dataset index to CSV |
| `/pm export tsv <dataset>` | Export dataset index to TSV |
| `/pm export summary` | Generate markdown summary report |
| `/pm export scripts --format kubejs --query orphan-items` | Generate KubeJS script |
| `/pm export scripts --format crafttweaker --query duplicate-recipes` | Generate CraftTweaker script |

### Audit

| Command | Description |
|---------|-------------|
| `/pm audit run` | Run all enabled auditors |
| `/pm audit run <id> [<id> ...]` | Run specific auditors |
| `/pm audit run --dry-run` | Run auditors but skip writing the report |
| `/pm audit cancel` | Stop the running audit; no report is written |
| `/pm audit list` | Show auditor registry with enabled/disabled status |
| `/pm audit diff` | Compare the last two audit reports |
| `/pm audit diff <runA> <runB>` | Compare two specific audit runs |

---

## Datasets

### Registries (5)
| Dataset | Description |
|---------|-------------|
| `registries/items` | All items with display name, stack size, durability, rarity, attribute modifiers, tier info, armor stats. Categorized (weapon, armor, tool, food, etc.) |
| `registries/blocks` | All blocks with hardness, blast resistance, light emission, state properties. Categorized (ore, stone, wood, plant, etc.) |
| `registries/entities` | All entity types with default attributes, loot table, dimensions, tracking range, tags. Categorized (hostile, passive, water, etc.) |
| `mobs` | Mob-specific subset with spawn egg mapping, boss detection, tags |
| `registries/fluids` | All fluids with temperature, density, viscosity, bucket item, block |

### Tags (3)
| Dataset | Description |
|---------|-------------|
| `tags/items` | All item tags with member lists |
| `tags/blocks` | All block tags with member lists |
| `tags/entities` | All entity type tags with member lists |

### Recipes & Loot (2)
| Dataset | Description |
|---------|-------------|
| `recipes` | All recipes with result item, ingredients, shaped patterns, cooking time, smithing details. Organized by type, mod, and output item |
| `recipe_graph` | Normalized AND/OR recipe dependencies, tag alternatives, producer/consumer indexes, bounded traversal diagnostics, and progression tiers with evidence/confidence |
| `quest_authoring` | Target-agnostic quest schema, objective/reward catalogs, recipe/progression graph, item catalog, and validation report |
| `loot_tables` | All loot tables with full pool/entry/condition/function data. Organized by namespace and path |

### Enchantments & Effects (3)
| Dataset | Description |
|---------|-------------|
| `enchantments` | All enchantments with levels, rarity, incompatibilities. Categorized by type |
| `mob_effects` | All status effects with attribute modifiers, color, category |
| `attributes` | All entity attributes with default/min/max values |

### World (3)
| Dataset | Description |
|---------|-------------|
| `biomes` | All biomes with climate, visual effects (colors, particles, sounds), mob spawn tables, raw codec data |
| `dimensions` | All dimensions with type properties (height, skylight, etc.) |
| `advancements` | All advancements with criteria triggers/conditions, rewards (XP, loot, recipes), display icons, requirements |

### Worldgen (3)
| Dataset | Description |
|---------|-------------|
| `worldgen/configured_features` | Configured features (codec-serialized) |
| `worldgen/placed_features` | Placed features (codec-serialized) |
| `worldgen/structures` | Structures (codec-serialized) |

### Other (7)
| Dataset | Description |
|---------|-------------|
| `sounds` | All sound events with inferred categories, subtitle keys. Categorized (entity, block, music, etc.) |
| `villager_trades` | Trades by profession and level with costs, results, XP |
| `spawn_eggs` | Spawn egg to entity type mapping |
| `game_rules` | All game rules with current values |
| `brewing_recipes` | Vanilla potion mixes and container mixes |
| `creative_tabs` | Creative mode tabs with item lists |
| `data_packs` | Loaded data packs with order and metadata |

### Data-Driven Registries (5)
| Dataset | Description |
|---------|-------------|
| `damage_types` | All damage types (1.20+ data-driven) |
| `trim_patterns` | Armor trim patterns with templates |
| `trim_materials` | Armor trim materials with ingredients |
| `painting_variants` | Painting variants with dimensions |
| `chat_types` | Chat type decoration/narration/style (1.20+ data-driven) |

---

## Output Structure

```
packmaster_dumps/
  <pack_id>/                        # Hash of modlist + versions
    <run_id>/                       # Timestamp-based run ID
      manifest.json                 # Pack metadata, timestamp, total_bytes, timings, dataset results;
                                    # written last, so a run folder without one did not finish
      index.json                    # Top-level summary with dataset pointers
      checksums.json                # SHA-256 hashes for all files (for diffing)
      modlist.json                  # Complete installed mod list
      README.txt                    # Human-readable explanation
      datasets/
        registries/items/
          by_mod/<namespace>/<path>.json
          index.json                # per entry: id, category, by_mod_path; category_summary
        recipes/
          by_type/<type>/<namespace>/<path>.json
          by_mod/<namespace>/<path>.json
          by_output/<item_ns>/<item_path>/<recipe>.json
          index.json
        ...
    diff_<runA>_vs_<runB>.json      # Diff reports
    summary.md                      # Markdown summary (from /pm export summary)
```

---

## Configuration

All settings are in `packmaster.toml` (generated in your config directory on first run).

### General
| Setting | Default | Description |
|---------|---------|-------------|
| `output_root` | `packmaster_dumps` | Output directory relative to game dir |
| `pretty_json` | `true` | Pretty-print JSON output |
| `include_indexes` | `true` | Generate per-dataset index.json |
| `include_checksums` | `true` | Generate checksums.json for diffing |
| `max_parallelism` | CPU/2 | Max threads for parallel dumps (1-64). Dumpers marked main-thread-only always run sequentially on the server thread regardless of this setting |
| `dump_on_world_load` | `false` | Auto-dump when world loads |
| `keep_runs` | `3` | Complete runs to keep per pack. After a successful dump, older complete runs and unfinished runs (no `manifest.json` or cancelled) are deleted, except a run folder containing a `.keep` file and the run in progress. `0` keeps every run |
| `min_free_disk_mb` | `1024` | Refuse to start a dump when free space is below this or below twice the last complete run's size (`total_bytes`), whichever is larger. `0` disables the fixed floor |
| `durable_writes` | `false` | Force every dump file to disk as it is written. Much slower (about 15 ms a file on some disks). When off, only `manifest.json` is forced, and it is written last |

### Progress
| Setting | Default | Description |
|---------|---------|-------------|
| `progress_display` | `BOSSBAR` | How the player who started a dump or audit sees its progress: `BOSSBAR` (only that player), `ACTIONBAR`, `CHAT` (every 10%) or `NONE`. Automatic world-load runs use it for every online operator. Console and RCON always get chat lines at every 10% |
| `progress_update_interval_ms` | `250` | How often the boss bar or action bar refreshes (50-5000) |

### Audit
| Setting | Default | Description |
|---------|---------|-------------|
| `audit_on_world_load` | `false` | Auto-run audit when world loads |
| `enabled_auditors` | `[skill_gates, treasure_bags, armor_sets, item_tags, tooltip_sync, legacy_content, mod_versions]` | Auditors to run (remove entries to disable individually) |
| `include_audit_in_dumps` | `true` | Attach audit report to `/pm dump all` output |

### External tool integration
External MCP connectivity is planned through MC-MCP. Pack Master has no standalone HTTP API or independently configurable network listener.

---

## Filter Syntax

Filters can be applied to dump commands using `--filter`:

```
/pm dump registries/items --filter namespace=minecraft
/pm dump registries/items --filter category=weapon
/pm dump registries/items --filter path_contains=diamond
/pm dump registries/items --filter namespace=minecraft,category=tool
```

Supported filter keys vary by dataset (use `/pm describe <dataset>` to check).

---

## Requirements

- Minecraft 1.21.1
- NeoForge 21.1.x
- Java 21
- JEI 19.76.1.484 is optional and client-only
- Works in singleplayer and dedicated servers; no Pack Master-owned network listener

## License

MIT
