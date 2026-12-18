# QuestGen2 Java Core Migration Plan

**Status:** Proposed; planning-only PR  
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

QuestGen2 includes an MIT license with a copyright notice naming Mysticpasta1. Before vendoring source-derived implementation, preserve the complete upstream notice in a dedicated third-party notice and add a Pack Master attribution entry. Confirm the repository's own licensing/redistribution terms before release; the Pack Master tree does not contain a root `LICENSE` file at the audited revision. Do not silently drop or rewrite the upstream copyright notice.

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
- Port evidence extraction for models, blockstates, recipes/results/ingredients, item tags, loot drops, advancements and lang keys.
- Keep `model`, `state`, `holdable`, and `hard` evidence sets distinct.
- Port mod ownership map and runtime KubeJS startup item parsing.
- Add adapters for Pack Master runtime item/tag/entity/biome/dimension snapshots. Prefer live runtime snapshots when available; preserve the QuestGen2 static-evidence fallback and clearly mark confidence/source.
- Port display-name validity, obtainability heuristics, skip globs, extra items, and tag lookup.

**Exit gate:** catalog results match golden fixtures and report evidence provenance per candidate item.

### Phase 3 — Classification, phrasing and generation planning

- Port token-tier vocabulary, category regexes, skip rules, color/variant stripping, family construction and sort order.
- Port title/description phrasing and deterministic seeded variation.
- Implement chapter expansion from pristine snapshots, new chapter coverage, grouping, layout, page breaks, task/reward generation, and dependency chaining.
- Preserve existing hand-authored quests verbatim except for the exact conservative repair cases specified by QuestGen2.
- Make planning pure: produce an immutable change set without writing. Add a separate apply step requiring explicit write mode.
- Ensure repeated runs are idempotent and do not duplicate generated chapters or quests.

**Exit gate:** golden generated-book fixtures match semantically; reruns are idempotent; original IDs and player progress remain stable.

### Phase 4 — Maintenance and specialized stages

- Port challenges/bosses and biome/dimension exploration using runtime data.
- Port item checks, structural audit, title lint, repair, regroup and relink.
- Repair must distinguish pristine/hand-authored quests from generated quests and must not rewrite hand-authored prose.
- Relink must map snapshots by chapter and position, translate old IDs, and bridge deleted dependency nodes without introducing self-links or cycles.
- Add dry-run change summaries and explicit destructive-operation confirmations for state deletion/reset.

**Exit gate:** each maintenance operation has fixtures for no-op, valid mutation, ambiguous case, malformed book and repeated execution.

### Phase 5 — Output adapters and Pack Master integration

- Implement FTB Quests directory reader/writer and atomic multi-file writes with backup/rollback behavior.
- Port Boundless exporter from the FTB intermediate model. Validate generated JSON against a versioned schema and verify all internal references.
- Replace the existing hand-built `QuestAuthoringExportDumper` catalog/generation logic with calls into the new core while preserving dataset identifiers and documented fields.
- Expose service methods to MCP as read-only preview operations; keep all writes behind explicit in-game commands and permission checks.
- Add `/pm quest` commands for inspect/index/plan/generate/newchapters/challenges/explore/repair/audit/check/regroup/relink/export. Dry-run is default; `--write` is mandatory for filesystem mutation.
- Preserve existing recipe graph, route and progression MCP tools. Integrate their outputs as optional authoring evidence rather than rewriting the recipe engine.
- Remove or retire duplicate quest-authoring logic only after the new Java service passes parity tests.

**Exit gate:** dedicated server startup, command permission checks, dataset export, MCP preview, FTB write/read and Boundless export all pass integration tests.

### Phase 6 — Cutover and removal of Python dependency

- Update README, command help, dataset docs, MCP docs and migration notes.
- Add a compatibility report describing intentional behavior changes and any Python-only legacy command removed.
- Keep the separate `architect/` Python tool untouched; it is not QuestGen2 and is outside this migration.
- Ensure normal Pack Master quest generation, repair, audit and export require only the packaged Java mod. No Python executable, script, subprocess, or network dependency may be required.
- Preserve source MIT notice and attribution in `THIRD_PARTY_NOTICES.md`.

**Exit gate:** clean Java 21 build and tests; no QuestGen2 Python runtime path in the quest-authoring feature; documented upgrade and rollback behavior.

## 6. Compatibility and cutover policy

- Replace Pack Master's current quest-authoring implementation with the Java QuestGen2 core, not a second parallel generator.
- Keep stable dataset names, schema versioning, MCP tool names and existing recipe graph JSON shapes unless a reviewed version bump is required.
- Keep Pack Master-specific capabilities (runtime registry extraction, recipe graph, costed routes, recipe-derived tiers, dump/diff/audit infrastructure, JEI and MC-MCP transport).
- Keep QuestGen2-specific behavior (jar evidence, chapter sizing, pristine snapshots, stable IDs, repair/relink, FTB SNBT and Boundless exporter).
- Default to dry-run. No generation, repair, regroup, relink or export may modify pack files without explicit write intent.
- All writes must be constrained to the configured FTB Quests output/state directories; never write into mod jars or arbitrary paths from untrusted pack metadata.
- Preserve existing player progress: quest IDs, task IDs and reward IDs are immutable unless a specific repair operation proves a replacement is necessary and reports it.
- Treat unsupported FTB task/reward types as preserved opaque data where possible; do not silently discard unknown fields during round-trip.

## 7. Test and quality strategy

- Unit tests for each pure-Java package and each ported rule.
- Golden parity tests against Python reference outputs for catalog, classification, generation, SNBT, repair, audit and Boundless.
- Property tests for SNBT parse/write stability, deterministic ID uniqueness, idempotent generation, path containment, and dependency graph integrity.
- Fuzz or mutation tests for malformed SNBT/JSON and hostile ZIP entries.
- Integration tests using in-memory runtime snapshot providers; NeoForge GameTest/server smoke tests for command wiring and lifecycle access.
- Regression tests for current Pack Master recipe graph, costed routes, progression tiers, MCP tools and dataset exports.
- CI gates: `./gradlew test`, `./gradlew build`, formatting/static analysis if adopted, and a dedicated-server startup smoke test.
- Release gate: compare a representative real modpack's generated FTB book and Boundless export with the Python reference, then inspect the book in-game.

## 8. Risks and mitigations

| Risk | Mitigation |
|---|---|
| Python behavior is implicit and fixture coverage is thin | Characterize first; build golden fixtures before porting |
| SNBT dialect differs from generic NBT/JSON parsers | Dedicated parser/writer and round-trip tests |
| Runtime-only content is missed by jar scanning | Runtime snapshot adapter plus static fallback with confidence metadata |
| Quest IDs or dependencies change and reset player progress | Stable signed-long IDs, pristine snapshots, parity checks and relink tests |
| Recipe-derived and lexical tiers are conflated | Keep them as distinct signals with provenance |
| Large mod jars cause memory/CPU pressure | Bounded parallel scanning, streaming ZIP reads, cache invalidation and profiling |
| Unknown FTB fields are lost | Opaque field preservation and forward-compatibility tests |
| Upstream license notice is lost during vendoring | Preserve full MIT notice and attribution in third-party notices |
| Python architect tool is accidentally coupled to this port | Explicitly exclude `architect/`; no shared runtime requirement |

## 9. Deliverables and acceptance checklist

- [ ] Java QuestGen2 core under `com.packmaster.questgen`, with no Minecraft imports.
- [ ] Ported pack config/path resolution and persistent state.
- [ ] Ported jar/mod/evidence scanner and item catalog/obtainability logic.
- [ ] Ported classification, family planning, phrasing and deterministic generation.
- [x] Initial pure-Java SNBT parser/writer (`Snbt`) and focused unit tests added; FTB book model and full parity remain outstanding.
- [ ] Ported chapter generation, new chapters, challenges and exploration stages.
- [ ] Ported repair, audit, check, lint, regroup and relink.
- [ ] FTB and Boundless output adapters.
- [ ] Pack Master command, dataset and MCP integration.
- [ ] Golden parity, unit, integration, regression and server smoke tests.
- [ ] Documentation, migration notes, and third-party MIT notice.
- [ ] Confirmed Java-only runtime for all QuestGen2 features.

## 10. Implementation status

Implementation has started on `feat/questgen2-java-core`.

### Completed initial slice

- Added `com.packmaster.questgen.format.snbt.Snbt`, a dependency-free Java 21 parser/writer for compounds, lists, quoted and bare keys, strings, numeric suffixes, unsuffixed decimal/exponent values, and byte/int/long arrays.
- Added focused JUnit 5 tests for nested FTB-shaped data, typed arrays, numeric types, namespaced keys, escaped text, and malformed/trailing input.
- Preserved the complete QuestGen2 MIT license in `LICENSE-QUESTGEN2.txt` and recorded upstream provenance in `THIRD_PARTY_NOTICES.md`.

### Not yet implemented

The parser is a foundation, not a completed QuestGen2 port. It has not yet been integrated into the FTB book reader/writer or Pack Master's quest-authoring pipeline. Pack discovery/configuration, jar evidence scanning, catalog and classification, generation stages, maintenance operations, Boundless export, commands, MCP/dataset integration, and golden parity fixtures remain outstanding. The existing Pack Master behavior has not been cut over.

No Gradle build or test run is claimed for this implementation slice. Keep the PR draft until the remaining implementation and validation gates above are met.
