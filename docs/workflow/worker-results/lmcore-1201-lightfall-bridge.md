### DONE: lmcore-1201-lightfall-bridge

## changed files

- `waterfall-bridge/pom.xml`
- `waterfall-bridge/src/main/java/cc/mcstory/lmcore/waterfallbridge/LmCoreWaterfallBridgePlugin.java`
- `waterfall-bridge/src/main/java/cc/mcstory/lmcore/waterfallbridge/LmCoreBridgeCommand.java`
- `waterfall-bridge/src/main/java/cc/mcstory/lmcore/waterfallbridge/ProxyRuntimeIdentity.java`
- `waterfall-bridge/src/test/java/cc/mcstory/lmcore/waterfallbridge/LmCoreBridgeCommandTest.java`
- `waterfall-bridge/src/test/java/cc/mcstory/lmcore/waterfallbridge/ProxyRuntimeIdentityTest.java`
- `scripts/Invoke-WaterfallBridgeSmoke.ps1`
- `docs/workflow/worker-results/lmcore-1201-lightfall-bridge.md`

## commands run

- `mvn -f waterfall-bridge/pom.xml test`
- `mvn -f waterfall-bridge/pom.xml package -DskipTests`
- `git diff --check`
- `mvn -f waterfall-bridge/pom.xml package -DskipTests -Dbridge.deploy.dir=F:/mcplugins/LmCore-v2/waterfall-bridge/target/proxy-plugins-smoke`
  - Result: failed before project logic because PowerShell/Maven parsed the dotted `-Dbridge.deploy.dir=...` argument incorrectly when unquoted.
- `mvn -f waterfall-bridge/pom.xml package -DskipTests "-Dbridge.deploy.dir=F:/mcplugins/LmCore-v2/waterfall-bridge/target/proxy-plugins-smoke"`
- `powershell -NoProfile -ExecutionPolicy Bypass -File scripts/Invoke-WaterfallBridgeSmoke.ps1 -SkipBuild -DryRun -PlayerName Bot -TargetServer cell-03`

## test output

- `mvn -f waterfall-bridge/pom.xml test`: BUILD SUCCESS; 13 tests run, 0 failures, 0 errors, 0 skipped.
- `mvn -f waterfall-bridge/pom.xml package -DskipTests`: BUILD SUCCESS; built `waterfall-bridge/target/lm-core-waterfall-bridge-1.1.0-SNAPSHOT.jar`; no default deploy copy task ran.
- `git diff --check`: passed with Git LF/CRLF warnings only; no whitespace errors.
- Quoted explicit deploy command: BUILD SUCCESS; copied bridge jar only to `waterfall-bridge/target/proxy-plugins-smoke`, then the temporary smoke directory was removed.
- Smoke dry-run: printed manual checklist including `lmcorebridge status` before `lmcorebridge servers`.

## implementation notes

- Added `ProxyRuntimeIdentity` to collect proxy name/version through standard Bungee API methods and package manifest metadata. This keeps Lightfall observable without adding a Lightfall compile-time dependency.
- Startup log now reports proxy identity as `proxy=..., version=..., implementation=..., class=...` and no longer hardcodes the environment as Waterfall-only.
- Added `/lmcorebridge status` so console/internal smoke can inspect proxy identity and registered server count.
- Changed `waterfall-bridge` package-phase deployment from default copy into Bukkit `paper-1.12.2/plugins` to an explicit `local-proxy-deploy` profile activated by `-Dbridge.deploy.dir=...`.
- Updated bridge smoke checklist to include `lmcorebridge status`.

## risks

- Worker itself did not start Lightfall because the contract forbade modifying a production proxy. Subsequent Codex-controlled test-cell smoke verified the tested Lightfall jar at runtime; see `knowledge/13-compatibility-1.20.1-plan.md` for current evidence.
- `ProxyRuntimeIdentity` depends on proxy implementation metadata being present in `getName()`, `getVersion()`, or package manifest fields; if a fork strips all metadata, diagnostics fall back to `unknown` plus implementation class name.
- The `bridge.deploy.dir` guard only blocks obvious `paper-*` Bukkit paths; operators still need to pass the actual proxy plugins directory.

## knowledge_candidates

- For Waterfall/Bungee bridge modules, `mvn package` should build the proxy plugin by default; local deploy should require an explicit proxy target such as `-Dbridge.deploy.dir=<proxy plugins dir>`.
- PowerShell users should quote dotted Maven system properties like `"-Dbridge.deploy.dir=..."` to avoid Maven prefix parsing errors.
