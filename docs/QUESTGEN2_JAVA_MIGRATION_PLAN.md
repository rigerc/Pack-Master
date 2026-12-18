# QuestGen2 Java Core Migration Plan

**Status:** Implementation in progress  
**Target:** Pack Master, NeoForge 1.21.1, Java 21  
**Source:** `rigerc/QuestGen2`  
**Branch:** `feat/questgen2-java-core`

## 1. Decisions

| Decision | Selected direction |
|---|---|
| Strategy | Shared QuestGen2 core becomes the canonical quest-generation implementation used by Pack Master |
| Integration | Java modules with explicit interfaces; no HTTP boundary and no Python runtime dependency |
| Compatibility | Replace overlapping Pack Master quest-authoring/classification behavior with QuestGen2 equivalents |
| Scope | Full functional port of QuestGen2, not an interface-only migration |
| Dependency | Vendor the Java implementation into Pack Master; retain source attribution and license notices |

The phrase “convert QuestGen2 to Java” is literal: Pack Master must not shell out to Python, bundle a Python interpreter, or require Python to generate or repair quests. QuestGen2's behavior is ported into Java and becomes part of the Pack Master codebase.

## 2. Repository audit

### Pack Master (`rigerc/Pack-Master`)

Audited `main` at `5c3fca350edb4248010ccb6a70ff6bd14214dce5`.

- NeoForge 1.21.1, Java 21, Gradle ModDev plugin; JUnit 5 is configured.
- Runtime extraction already covers registries, recipes, loot, advancements, tags, biomes, dimensions, worldgen and other datasets.
- Recipe/progression code already exists under `com.packmaster.common.recipe`: normalized recipe definitions, AND/OR ingredient groups, graph indexes, dependency queries, costed routes, and explainable recipe-derived tier inference.
- Quest authoring already exists as a target-agnostic `quest_authoring` dataset, with schema, objective/reward catalogs, recipe graph, item catalog and validation output.
- MCP integration exposes read-only quest-authoring preview and recipe/progression tools over the bundled MC-MCP transport. The README explicitly says Pack Master does not start its own REST listener.
- The repo also contains a Java audit framework, command registration, dump/diff/export infrastructure, optional JEI integration, and a separate Python `architect/` tool. The Python architect tool is outside this QuestGen2 port and must not become a runtime dependency.
- Existing unit tests are concentrated in the recipe graph, route and tier-analysis packages. The migration therefore needs substantial new pure-Java tests around quest formats, evidence and generation.

### QuestGen2 (`rigerc/QuestGen2`)

Audited `main` at `e01b5b7b8241f3b1e50b420117ab440cbac375b7`.

QuestGen2 is a Python application with a command-line orchestrator (`questgen.py`) and modules covering:

- Pack discovery, path resolution, per-pack configuration and persistent state (`config.py`).
- Mod ownership mapping and jar scanning (`modmap.py`, `evidence.py`, `index2.py`).
- Item identity, display names, runtime registrations, tags and obtainability filtering (`names.py`, `check_items.py`, `mobs.py`, `worlds.py`).
- Item classification, families, tier vocabulary, phrasing and chapter themes (`classify.py`, `phrasing.py`, `themes.py`, `names.py`).
- Existing-chapter expansion, new chapter creation, challenge/boss chapters and biome/dimension exploration (`generate.py`, `newchapters.py`, `challenges.py`, `explore.py`, `pages.py`).
- SNBT parsing/writing, quest ID allocation, grouping and dependency management (`snbt.py`, `regroup.py`, `relink.py`).
- In-place repair, structural audit and item-evidence checks (`repair.py`, `audit.py`, `check_items.py`, `lint_titles.py`).
- FTB Quests output and a Boundless questpack exporter (`boundless.py`).

The project README establishes important behavioral invariants: dry-run by default; only write on explicit request; preserve existing quest IDs, tasks, rewards and positions; generate from a pristine snapshot to avoid stacking generated quests; do not mutate hand-authored quest prose; and keep per-pack decisions in pack configuration. These are acceptance requirements for the port, not optional implementation details.

The visible automated test suite is currently small (the Boundless exporter test file); broad behavioral characterization tests must be added before replacing the Python implementation.

### License and provenance

QuestGen2 includes an MIT license with a copyright notice naming Mysticpasta1. The complete upstream notice is preserved in `LICENSE-QUESTGEN2.txt` and attributed in `THIRD_PARTY_NOTICES.md`. Confirm the repository's own licensing/redistribution terms before release; the Pack Master tree does not contain a root `LICENSE` file at the audited revision. Do not silently drop or rewrite the upstream copyright notice.

## 3. Target architecture

All quest-generation logic is pure Java and independent of Minecraft classes. NeoForge-specific code supplies runtime snapshots and invokes the core through interfaces.

```
NeoForge runtime / Pack Master datasets
        |
        +-- RuntimeSnapshotProvider
        |     registries, tags, entities, biomes, dimensions, advancements
        |
        +-- PackSourceProvider
        |     mod jars, KubeJS startup scripts, FTB quest directory,
        |     per-pack config and persisted evidence
        |
        v
com.packmaster.questgen (pure Java, no net.minecraft imports)
        |
        +-- config       PackContext, PackConfig, path resolution
        +-- evidence     JarScanner, ModMap, EvidenceIndex
        +-- catalog      ItemRecord, names, tags, mobs, worlds
        +-- classify     Category, TierVocabulary, FamilyPlanner
        +-- author       QuestBook, Chapter, Quest, Task, Reward
        +-- layout       deterministic IDs, positions, pages, dependencies
        +-- stages       generate, new chapters, challenges, explore
        +-- maintenance  repair, audit, check, regroup, relink, lint
        +-- format       SNBT reader/writer, FTB adapter, Boundless exporter
        |
        v
Pack Master adapters
        +-- /pm quest ... commands
        +-- quest_authoring dump dataset
        +-- pm_quest_authoring_preview MCP tool
        +-- existing recipe graph / route / progression APIs
```

### Dependency and boundary rules

1. `com.packmaster.questgen` must not import `net.minecraft.*`, NeoForge classes, command APIs, or MCP classes.
2. Runtime extraction is supplied through small interfaces and immutable DTOs. Unit tests use in-memory fixtures.
3. Java 21 records/sealed types are appropriate for the domain model, but serialized field names and SNBT semantics must match the source behavior.
4. Use the existing Pack Master JSON stack and Gradle dependencies where possible. Do not add a Python bridge or a second HTTP service.
5. Keep Pack Master recipe graph and costed route analysis as a separate domain service. QuestGen2's name-token tier heuristic is not equivalent to recipe-derived progression tiers. The authoring pipeline may consume both as independent evidence signals; it must not pretend one replaces the other.
6. Keep the existing `quest_authoring` dataset and MCP tool contracts stable where practical. Extend them versionedly when FTB/Boundless generation details are added.

## 4. Functional port map

| QuestGen2 source | Java destination | Port requirements |
|---|---|---|
| `config.py` | `questgen.config` | Instance discovery, explicit path/slug precedence, per-pack JSON defaults, path safety, state isolation |
| `modmap.py` | `questgen.evidence` | Jar-to-mod/namespace ownership map; deterministic output |
| `evidence.py`, `index2.py` | `questgen.evidence` | Scan jar ZIP entries and JSON for models, blockstates, recipes, tags, loot, advancements and lang; distinguish holdable item evidence from blockstate-only evidence |
| `names.py`, `check_items.py` | `questgen.catalog` | Display-name validation, runtime KubeJS item registration parsing, tag membership, obtainable/skip rules, diagnostics |
| `mobs.py`, `worlds.py` | `questgen.catalog` | Runtime entity/boss, biome and dimension metadata normalization and grouping |
| `classify.py`, `themes.py` | `questgen.classify` | Category rules, skip categories, tier tokens, variant/color stripping, family formation and deterministic ordering |
| `phrasing.py` | `questgen.author` | Deterministic title/description generation, pluralization, escaping and phrase variation |
| `generate.py`, `newchapters.py` | `questgen.stages` | Expand pristine chapters, add uncovered mod chapters, preserve existing authored content and stable progress IDs |
| `challenges.py`, `explore.py`, `pages.py` | `questgen.stages` | Mob quotas/boss quests, biome/dimension chapters, page breaks and dependency chaining |
| `snbt.py` | `questgen.format.snbt` | Tolerant FTB SNBT parser/writer including typed numeric suffixes, arrays, namespaced keys and escaped strings |
| `regroup.py`, `relink.py` | `questgen.maintenance` | Group snapshots, order indices, position-based quest matching, deleted-node dependency bridging |
| `repair.py`, `audit.py`, `lint_titles.py` | `questgen.maintenance` | Repair generated content conservatively; validate global IDs, dependencies, group links, layout and text |
| `boundless.py` | `questgen.format.boundless` | FTB intermediate model to current Boundless category/subcategory/questpack JSON mapping |
| `questgen.py` | `QuestGenService` + command registration | One orchestration API, stage ordering, dry-run default, explicit write authorization |

## 5. Detailed implementation sequence

### Phase 0 — Characterization and migration fixtures

- Build a checked-in fixture pack containing representative mod jars/metadata, a KubeJS startup registration, item tags, entity/biome/dimension snapshots, an existing FTB book, pristine chapter snapshots, and a Boundless export fixture.
- Capture Python reference outputs for evidence indexes, mod maps, classification families, generated chapter plans, SNBT round-trips, audits, repair diffs, and Boundless JSON.
- Include adversarial cases from the source documentation: tooltip-shaped lang keys, format-string display names, blockstate-only IDs, runtime-created items, unobtainable debug/example items, signed-long quest ID bounds, deleted dependencies, ampersands in titles, and duplicate IDs.
- Convert outputs into golden fixtures. Where nondeterministic ordering exists in Python, canonicalize only the comparison representation, not the actual semantic contract.

**Exit gate:** fixture corpus and behavioral specifications are reviewed before the old behavior is replaced.

### Phase 1 — Pure-Java domain and formats

- Introduce immutable domain records for pack context/configuration, item evidence, item catalog entries, chapters, quests, tasks, rewards, groups, and generation diagnostics.
- Implement secure pack path resolution and state directory layout.
- Implement SNBT parse/write with typed numeric values, byte/int/long arrays, quoted and bare namespaced keys, escaped strings, and robust parse errors with source offsets.
- Implement deterministic FTB-compatible ID allocation constrained to signed Java long range.
- Add round-trip, malformed-input, path traversal and deterministic serialization tests.

**Exit gate:** SNBT and domain model pass fixtures without any Minecraft runtime.

### Phase 2 — Evidence and catalog ingestion

- Implement ZIP/JAR scanner with bounded parallelism, safe ZIP entry handling, deterministic merge, and per-jar error reporting.
- Port evidence extraction for models, blockstates, recipes/results/ingredients, item tags, loot drops, advancements and lang.
- Keep `model`, `state`, `holdable`, and `hard` evidence sets distinct.
- Port mod ownership map and runtime KubeJS startup item parsing.
- Add adapters for Pack Master runtime item/tag/entity/biome/dimension snapshots. Prefer live runtime snapshots when available; preserve the QuestGen2 static-evidence fallback and clearly mark confidence/source.
- Port display-name validity, obtainability heuristics, skip globs, extra items, and GTCEu generated-item reconstruction.

**Exit gate:** evidence and catalog outputs match the Python golden fixtures and have explainable provenance.

### Phase 3 — Classification and generation

- Port item categories, tier vocabulary, variant stripping, family planning, stable ordering, and phrasing.
- Preserve the distinction between lexical tiers and recipe-derived progression tiers.
- Port existing chapter expansion from pristine snapshots, new mod chapters, challenge/boss chapters, and biome/dimension exploration.
- Port page sizing, positions, row wiring, dependency leaves, chapter grouping, and stable ID allocation.
- Keep dry-run as the default. Write only after explicit authorization.

**Exit gate:** generated chapter plans and serialized FTB books match reviewed golden fixtures, with no edits to pre-existing authored quests.

### Phase 4 — Maintenance and export

- Port repair, audit, item check, title lint, regroup, and relink.
- Preserve quest/task/reward IDs and hand-authored prose during repairs.
- Port the Boundless exporter from the FTB intermediate model and validate output against golden JSON.

**Exit gate:** maintenance diffs are conservative and Boundless exports pass parity fixtures.

### Phase 5 — Pack Master integration and cutover

- Expose a single `QuestGenService` to command, dataset, and MCP adapters.
- Reuse existing Pack Master runtime snapshots and recipe graph without conflating evidence types.
- Keep existing dataset/MCP contracts stable or version extensions.
- Add server smoke tests and document command usage, data paths, write authorization, and rollback.
- Cut over overlapping quest-authoring behavior only after all acceptance gates pass.

**Exit gate:** Java-only runtime, full regression suite, and documented rollback; no Python runtime is needed.

## 6. Non-goals

- Rewriting the separate `architect/` tool.
- Adding an HTTP server or remote Python service.
- Replacing Pack Master's recipe graph with QuestGen2 name-token heuristics.
- Requiring Minecraft classes in the core domain.
- Automatically rewriting hand-authored quest prose or resetting player progress.

## 7. Risk register

| Risk | Mitigation |
|---|---|
| QuestGen2's behavioral coverage is thin | Characterize first; build golden fixtures before porting |
| SNBT dialect differs from generic NBT/JSON parsers | Dedicated parser/writer and round-trip tests |
| Runtime-only content is missed by jar scanning | Runtime snapshot adapter plus static fallback with confidence metadata |
| Quest IDs or dependencies change and reset player progress | Stable signed-long IDs, pristine snapshots, parity checks and relink tests |
| Recipe-derived and lexical tiers are conflated | Keep them as distinct signals with provenance |
| Large mod jars cause memory/CPU pressure | Bounded parallel scanning, streaming ZIP reads, cache invalidation and profiling |
| Unknown FTB fields are lost | Opaque field preservation and forward-compatibility tests |
| Upstream license notice is lost during vendoring | Preserve full MIT notice and attribution in third-party notices |
| Python architect tool is accidentally coupled to this port | Explicitly exclude `architect/`; no shared runtime requirement |

## 8. Deliverables and acceptance checklist

- [ ] Java QuestGen2 core under `com.packmaster.questgen`, with no Minecraft imports.
- [x] Initial pure-Java pack root discovery, validated path configuration, state/game path separation and traversal protection; JSON persistence and full resolution precedence remain outstanding.
- [ ] Complete jar/mod/evidence scanner integration and full item catalog parity (including GTCEu runtime material reconstruction).
- [ ] Ported classification, family planning, phrasing and deterministic generation.
- [x] Initial pure-Java SNBT reader/writer with FTB whitespace-separated syntax and focused unit tests.
- [x] Loss-preserving FTB chapter model with structural validation.
- [x] Deterministic FTB-compatible signed-safe quest ID allocator.
- [x] Initial bounded JAR evidence scanner for models, blockstates, recipes, item tags, loot, advancements and English lang keys.
- [x] Initial NeoForge/Fabric/Quilt mod metadata and namespace ownership scanner.
- [x] Initial item catalog rules for evidence/live-registry selection, display-name validation, fallback naming, skip globs and unobtainable developer-item filtering.
- [x] KubeJS startup-script item registration scanner with explicit extra-item support and a bounded script size.
- [ ] Full FTB serialization parity, FTB book/group model and fixture corpus.
- [ ] Ported chapter generation, new chapters, challenges and exploration stages.
- [ ] Ported repair, audit, check, lint, regroup and relink.
- [ ] Boundless exporter.
- [ ] Pack Master command, dataset and MCP integration.
- [ ] Golden parity, unit, integration, regression and server smoke tests.
- [ ] Full migration documentation and release validation.
- [ ] Confirmed Java-only runtime for all QuestGen2 features.

## 9. Implementation status

Implementation is active on `feat/questgen2-java-core`.

### Completed in this increment

- Extended `Snbt` to accept FTB's whitespace-separated compounds and lists as well as conventional comma-separated SNBT; namespaced bare keys, typed arrays, numeric suffixes, booleans, quoted strings, and offset-bearing parse errors are covered.
- Added `FtbChapter`, a loss-preserving view of a chapter file. It retains unknown root/quest/task/reward fields, exposes chapter metadata and quests, appends quests without replacing existing entries, and checks chapter/quest/task/reward ID uniqueness and shape.
- Added `QuestIdAllocator` matching QuestGen2's MD5 seed/counter strategy and clearing the high bit so IDs remain valid signed Java longs.
- Added focused tests for FTB-shaped chapter parsing, round trips, unknown-field preservation, duplicate IDs, whitespace-separated syntax, deterministic ID allocation, Prism-style `.minecraft` discovery, and path traversal rejection.
- Added `PackConfig` defaults/validation and `PackContext` for game-root discovery, state/game path separation, standard FTB/KubeJS paths, and persisted-first dump lookup.
- Added `EvidenceIndex` and `JarEvidenceScanner`: bounded parallel ZIP/JAR reads, an 8 MiB JSON entry cap, separate model/state/holdable evidence, recipe/tag/loot/advancement extraction, and language-key collection. Bad JARs are reported without discarding other scan results.
- Added `ModMap` and `ModMapScanner` for NeoForge TOML and Fabric/Quilt JSON metadata, declared mod IDs, asset namespaces, display names, and deterministic namespace ownership.
- Added `ItemCatalog` for live-registry/evidence selection, runtime extras, display-name validation and fallback naming, skip globs, and QuestGen2's positional junk-ID rules. GTCEu material reconstruction remains outstanding.
- Added `RuntimeItemScanner` for recursive KubeJS startup-script `.create(...)` registrations, implicit `kubejs:` namespace normalization, and explicit extra items.

### Remaining

Pack configuration JSON persistence and full selection precedence remain outstanding. The evidence scanners and item catalog are not yet integrated with persistent caches or Pack Master's runtime item/tag snapshots. Classification, generation stages, maintenance operations, Boundless export, command/MCP/dataset integration, and full Python parity fixtures also remain outstanding. The new format model is not yet wired into the live Pack Master quest-authoring pipeline. Existing runtime behavior has not been replaced.

No successful Gradle build or test run is claimed yet. Keep the PR draft until implementation and validation gates pass.
