# Implementation status

Target: Minecraft 1.21.1 / NeoForge 21.1.x / Java 21
Optional client integration: JEI 19.76.1.484
Bundled MCP transport: MC-MCP 0.8.1 (upstream commit e9217e7b778daaec8b48681778291fe28c98cb77)
Working branch: feat/neoforge-1.21.1-jei-recipe-progression
Draft PR: https://github.com/rigerc/Pack-Master/pull/1

## Implemented

- Migrated Pack Master from Forge 1.20.1 / Java 17 to NeoForge 1.21.1 / Java 21.
- Removed Pack Master's standalone JDK HTTP server, lifecycle hooks, REST handlers, and HTTP-only configuration. Pack Master owns no network listener.
- Vendored MC-MCP Java runtime source, mixin configuration, access transformer, client localization, ghost-builder UI, and Python architect/knowledge source snapshot under MIT. Upstream commit and license notices are recorded in MC_MCP_VENDORING.md, LICENSE-MC-MCP.txt, and THIRD_PARTY_NOTICES.md.
- Bundled MC-MCP as a second mod ID in the Pack Master jar. Its original client/singleplayer and dedicated-server runtimes, tools, actions, chat bridge, ghost builder, and optional spark integration remain intact.
- MC-MCP is the only MCP transport: client/integrated server on port 47860 and dedicated server on port 47870. Existing action controls remain disabled by default; dedicated-server token generation and LAN allowlist behavior are retained.
- Extended MC-MCP's MCP implementation with resources/list, resources/read, prompts/list, and prompts/get, while retaining tools/list and tools/call.
- Hardened MCP request handling with a bounded worker pool, request-body size limit, per-IP rate limiting, exact /mcp path enforcement, origin validation, and existing bearer-token checks.
- Added read-only Pack Master MCP tools: pm_status, pm_datasets, pm_recipe_graph_summary, pm_recipe_producers, pm_recipe_consumers, pm_recipe_dependencies, pm_production_chains, pm_progression_tier, and pm_quest_authoring_preview.
- Added Pack Master MCP resources for status, datasets, recipe graph summary, progression, and quest schema; added prompts for progression analysis and target-agnostic questline design.
- Added a Pack Master navigation button to the original MC-MCP ghost builder. New sections: Overview, Recipe Explorer, Progression, and Quest Authoring. The existing ghost builder remains the default MC-MCP interface.
- Added loader-neutral recipe models, deterministic producer/consumer indexes, bounded upstream/downstream traversal, and cycle diagnostics.
- Added progression inference with configurable foundational items, explicit tier overrides, evidence, confidence, and unclassified-item reporting.
- Added runtime recipe snapshot adapter, recipe_graph dataset, and target-agnostic quest_authoring export preset.
- Added optional client-only JEI API/runtime integration and progression recipe category.
- Added JUnit tests for recipe graph, progression, and query semantics.

## Remaining acceptance work

- Run the full CI build and dedicated-server smoke test after MC-MCP vendoring/integration changes.
- Complete an interactive Minecraft client test for the ghost builder, Pack Master navigation, JEI category, and optional-mod behavior.
- Verify MCP protocol behavior with a real MCP client for client and dedicated-server endpoints, including resources/prompts and bearer-token rejection.
- Verify LLM ghost generation after a user configures Python, the architect virtual environment, and their own API key. The key is not bundled.
- Confirm downstream quest-system import against a real target schema; the authoring schema is intentionally target-agnostic.

## Architecture constraints

- MC-MCP is the only external MCP transport. Do not reintroduce a Pack Master HTTP server or REST API.
- JEI is optional and client-only; no JEI types may be referenced by common/dedicated-server entrypoints.
- Recipe graph and progression logic remain independent of JEI/MCP.
- All Pack Master quest-authoring MCP tools are read-only. Export preview returns data and does not write files.
- Existing MC-MCP actions retain their upstream config gates; arbitrary command execution remains separately gated by actionsCommands.
