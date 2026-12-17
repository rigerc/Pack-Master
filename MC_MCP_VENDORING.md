# MC-MCP vendoring record

## Upstream snapshot

- Repository: https://github.com/watdafawx/mc-mcp
- Branch: main
- Vendored commit: e9217e7b778daaec8b48681778291fe28c98cb77
- Upstream build target: NeoForge 1.21.1, Java 21
- Upstream gradle.properties declares mod_license=MIT; the user confirmed the upstream project is MIT-licensed.
- The upstream snapshot did not include a standalone LICENSE file. The MIT grant text is included in LICENSE-MC-MCP.txt, with attribution and source pin in THIRD_PARTY_NOTICES.md.

## Vendored scope

- Complete Java runtime source under src/main/java/dev/watdafawx/mcmcp/.
- Required mixin configuration, access transformer, and English localization under src/main/resources/.
- Python ghost architect implementation, layouts, mod profiles, and knowledge assets under architect/; generated design/export artifacts and test fixtures are not copied.
- Upstream MC-MCP remains a separate mod ID (mcmcp) in the same jar and source set as Pack Master (packmaster).

## Local integration changes

- Added PackMasterMcpTools and registered it with both MC-MCP runtime modes.
- Added read-only Pack Master MCP tools, resources, and prompts using the pm_* namespace and packmaster:// URIs.
- Extended MCP resource/prompt protocol methods and bounded HTTP request handling.
- Added Pack Master navigation to the original MC-MCP ghost-builder screen; original MC-MCP functionality remains available.
- Pack Master no longer starts a standalone HTTP server. MC-MCP is the only network transport.

## Integration constraints

- Preserve client/singleplayer and dedicated-server modes, original MC-MCP tool/action groups, and default ghost-builder UI.
- Keep action gating as upstream defaults: actions=false, actionsCommands=false.
- Dedicated-server access continues to require a bearer token and allowlist match.
- Quest-authoring tools are read-only; preview does not write files.
- JEI remains optional and client-only.
