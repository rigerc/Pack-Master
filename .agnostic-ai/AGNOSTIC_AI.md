# Pack Master — NeoForge 1.21.1 Mod

## Quick Reference
- **Mod ID**: `packmaster` (also ships the bundled `mcmcp` mod in the same jar)
- **Package**: `com.packmaster`
- **Version**: see `mod_version` in `gradle.properties`
- **MC**: 1.21.1 | **NeoForge**: 21.1.x (`neo_version`) | **Java**: 21
- **Build plugin**: ModDevGradle (`net.neoforged.moddev`), official Mojang mappings

## Build
- `./gradlew build`: full build with tests
- `./gradlew compileJava`: compile only
- `./gradlew test`: JUnit 5 tests (`src/test/java`, recipe graph and progression logic)
- `./gradlew runClient` / `runServer`: dev runs in `run/` and `run-server/` (both are local test artifacts and gitignored). `runClient` quick-plays into the singleplayer world named `world`.

## Dependencies
- **JEI**: optional, client only (`compileOnly` API, recipe/progression category in `client/jei`)
- **Create**: optional; `compileOnly` for `neoforge/recipe/compat/CreateRecipeExtractor`, which reads Create's recipe classes directly. Create, Ponder, Flywheel and Registrate are only in the dev runtime for smoke tests. Never hard-require Create at runtime.
- **MC-MCP**: vendored, not a dependency (see below)

## Layout
- `com.packmaster.common`: loader-agnostic logic (recipe graph, routes and progression tiers in `common/recipe`, analysis, audit, diff, export, config, atomic I/O)
- `com.packmaster.forge`: commands (`/pm`), event wiring and the dataset dumpers. The package name is historical; the code targets NeoForge.
- `com.packmaster.neoforge`: NeoForge runtime adapters (recipe extraction, the live recipe graph) and `compat/` shims for Forge-style registry APIs
- `com.packmaster.mcp.PackMasterMcpTools`: read-only `pm_*` MCP tools, resources and prompts
- `com.packmaster.client`: JEI plugin and screens
- `dev.watdafawx.mcmcp`: vendored MC-MCP source (MIT). Integration rules and local patches are recorded in `MC_MCP_VENDORING.md`; keep that file updated when changing vendored code.

## Notes
- Dumps Minecraft and modded data into organized, query-friendly folder structures under `packmaster_dumps/` (configurable `output_root`). Writes are deterministic and atomic.
- Config: `config/packmaster-common.toml`; `[progression]` holds `foundational_items` and `declared_item_tiers` (fluids use a `fluid:` prefix).
- MC-MCP is the only network transport: client `http://127.0.0.1:47860/mcp`, dedicated server `:47870/mcp` with a bearer token. Pack Master tools stay read-only; MC-MCP actions stay off by default.
- Mixins: only MC-MCP's (`mcmcp.mixins.json`). Pack Master itself uses no mixins; don't add any.
- AI tool config is managed by agnostic-ai: edit specs under `.agnostic-ai/` (this file, `skills/`) and run `agnostic-ai sync`. `CLAUDE.md` and `AGENTS.md` are generated; don't edit them.
