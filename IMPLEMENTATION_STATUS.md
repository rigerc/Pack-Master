# Implementation status

Target: Minecraft 1.21.1 / NeoForge 21.1.x / Java 21  
Optional client integration: JEI 19.76.1.484  
Working branch: `feat/neoforge-1.21.1-jei-recipe-progression`  
Draft PR: https://github.com/rigerc/Pack-Master/pull/1

## Implemented in the current branch

- Removed Pack Master's standalone JDK HTTP server, lifecycle hooks, REST handlers, and HTTP-only configuration. Pack Master does not own a second network listener or REST API.
- Migrated the project to NeoForge ModDev, Java 21, NeoForge mod metadata, and the 1.21.1 API.
- Migrated the mod entrypoint, config specification, server lifecycle, reload, tick, command event wiring, registry access, recipe holders, advancement holders, loot registries/codecs, item components, enchantments, effects, and other changed APIs.
- Added Pack Master-local registry adapters backed by Minecraft/NeoForge registries.
- Added loader-neutral recipe models preserving AND/OR ingredient groups, alternatives, tags, quantities, outputs, provenance, and completeness.
- Added deterministic producer/consumer indexes, bounded upstream/downstream traversal, and cycle diagnostics.
- Added conservative progression tier inference with configurable foundational items, declared tier overrides, evidence, confidence, and unclassified-item reporting.
- Added a runtime recipe snapshot adapter for server and client recipe managers.
- Added the `recipe_graph` dataset exporter with normalized recipe definitions, producer/consumer indexes, progression assignments, evidence, unclassified items, and cycle diagnostics.
- Added the target-agnostic `quest_authoring` export preset: JSON Schema, objective/reward catalogs, recipe/progression graph, item catalog, and validation report. It exports a schema/catalog, not authored quest instances.
- Added a read-only recipe graph query facade for producers, consumers, bounded dependency trees, ingredient alternatives, cycles, and progression tier lookups.
- Added optional client-side JEI API/runtime dependencies and a progression category that displays recipe inputs, outputs, and tier metadata.
- Added JUnit tests for recipe graph indexing/traversal, progression inference, and the read-only query facade.
- Documented the MC-MCP source snapshot and license verification gate in `MC_MCP_VENDORING.md`.

## Still outstanding

- Vendor MC-MCP and integrate its existing actions/tools, MCP resources/prompts, and Pack Master read-only `pm_*` quest-authoring tools. This is blocked pending verifiable upstream license text; the current upstream repository metadata declares MIT, but its source tree has no license file.
- Preserve the MC-MCP default main menu while adding Pack Master, Recipe Explorer, Progression, and Quest Authoring sections. This depends on the MC-MCP integration being legally vendorable.
- Complete JEI runtime acceptance tests for resource/recipe refresh, client/server connection lifecycle, and optional-mod behavior. The API/plugin compiles; the dedicated-server smoke test confirms no JEI class is needed server-side.
- Complete interactive client acceptance testing and visual review.
- Confirm downstream quest-system import against a real target schema; the export schema is intentionally target-agnostic.

## Validation status

- NeoForge 1.21.1 / Java 21 GitHub Actions `test build` passes.
- Dedicated-server smoke test passes: CI starts the NeoForge server, verifies the Pack Master initialization log, and confirms the server reaches its normal `Done` startup message.
- JEI API integration compiles against JEI 19.76.1.484.
- The query-service test fixture was corrected to expect the graph's deterministic sorted alternative order; the subsequent full test/build run passed.
- No local interactive Minecraft client or JEI UI test has been completed.
- The feature PR remains a draft and is not ready to merge as a complete MC-MCP integration.

Successful CI run: https://github.com/rigerc/Pack-Master/actions/runs/49695838717

## Architecture constraints

- Pack Master must not start a standalone HTTP server or expose REST endpoints.
- MC-MCP is the only external MCP transport.
- JEI is optional and client-only; no JEI types may be referenced by common/dedicated-server entrypoints.
- Recipe graph and progression analysis remain loader-neutral and independent of JEI/MCP.
- Pack Master quest-authoring MCP tools remain read-only; export preview returns data and does not write files.
