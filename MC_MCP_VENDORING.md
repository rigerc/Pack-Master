# MC-MCP vendoring record

## Upstream snapshot inspected

- Repository: https://github.com/watdafawx/mc-mcp
- Branch: `main`
- Commit: `e9217e7b778daaec8b48681778291fe28c98cb77`
- Upstream build target: NeoForge 1.21.1, Java 21
- Upstream metadata declares `mod_license=MIT` and the mod metadata interpolates that value as its license.

## License verification gate

The inspected upstream Git tree contains no root `LICENSE`, `LICENSE.txt`, or equivalent license text. A metadata string declaring “MIT” is not a substitute for the license grant and required notice text. Do not copy or vendor the upstream source into this repository until the upstream author supplies the MIT license text or otherwise confirms the applicable license terms in a verifiable way.

Once verified, vendor the complete runtime source and required resources (including mixin configuration and access transformer) rather than a partial hand-picked subset. Preserve the upstream copyright and license notices, record the exact upstream commit, and keep Pack Master integration changes isolated and documented.

## Integration constraints

- MC-MCP remains the only network transport; Pack Master must not add another HTTP listener or REST API.
- Preserve MC-MCP's existing tool/action groups and its client and dedicated-server runtime modes.
- Add Pack Master MCP tools/resources/prompts under the `pm_` namespace.
- Keep quest-authoring tools read-only. Export preview may return structured data but must not write files.
- Keep JEI optional and client-only; no JEI class may be loaded by dedicated-server code.
- Retain MC-MCP's default main menu/interface and add Pack Master, Recipe Explorer, Progression, and Quest Authoring sections without replacing its existing controls.
