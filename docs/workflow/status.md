---
phase: done
qa_mode: plugin
current_sprint: lmcore-1201-lightfall
updated: 2026-06-22
---

# LmCore-v2 1.20.1 / Lightfall Workflow

## Goal

Bring the Bukkit-side LmCore plugin and the proxy-side LmCoreWaterfallBridge into the same 1.20.1 compatibility track, with Lightfall treated as the current target BC/Waterfall fork.

## Scope

- Task 1: `lmcore-1201-core`
- Task 2: `lmcore-1201-lightfall-bridge`

## Global Stop Rules

- Keep single-jar dual-version compatibility unless Codex explicitly approves a split.
- Do not use Java 17 language features or Java 17-only APIs in main plugin or bridge code.
- Workers are not alone in the codebase; do not revert existing 2026-06-21 compatibility edits.
- Core worker must not modify `waterfall-bridge/**`.
- Bridge worker must not modify Bukkit main plugin code under `src/main/java/**`, `src/test/java/**`, or `src/main/resources/**`.
- Do not write secrets or real local passwords into docs, configs, or reports.
- Runtime smoke must clean up test-cells: stop, release lease, restore temporary files, verify ports.

## Current State

- The main plugin already has first-pass runtime compatibility observability:
  - `/lmcore status` includes a `运行兼容` section.
  - `/lmcore deps` includes `Runtime compatibility`.
  - `RuntimeCompatibilityStatus` reports Java runtime, Java 8 bytecode target, single-jar strategy, Bukkit version, legacy/modern flags.
- Verified before this workflow:
  - `mvn -Dtest=RuntimeCompatibilityStatusTest,LmCoreCommandTest test`
  - `mvn test`
  - `mvn -f waterfall-bridge/pom.xml test`
  - `mvn package -DskipTests`
  - `cell-06` Arclight 1.20.1 smoke for `/lmcore status`, `/lmcore deps`, `/lmcore testdb`, runtime eval, `/lmcore reload`.
- Static inspection of `F:/360下载/lightfall (1).jar` shows Lightfall still exposes the `net.md_5.bungee.*` / Waterfall-style API used by `LmCoreWaterfallBridge`, including `ServerConnectEvent`, `Reason.PLUGIN_MESSAGE`, `ProxiedPlayer.connect(ServerInfo, Reason)`, and `Server.sendData(...)`.
- Subsequent runtime smoke verified the same bridge artifact on the tested Lightfall jar: legacy backend `cell-02 -> cell-03` transfer succeeded, and modern 1.20.1 backend `cell-06 -> cell-07` passed both `success` and `source-timeout`.
- Complete 1.20.1 Phase 2 matrix is not done yet; README must not claim full official 1.20.1 support.

## Current Contracts

- `docs/workflow/tasks/lmcore-1201-core.md`
- `docs/workflow/tasks/lmcore-1201-lightfall-bridge.md`

## Final QA Gate

- `mvn "-Dtest=RuntimeCompatibilityStatusTest,LmCoreCommandTest" test`: PASS, 18 tests.
- `mvn test`: PASS, 125 tests.
- `mvn package -DskipTests`: PASS, main plugin jar built and copied by existing local Paper deploy rule.
- `mvn -f waterfall-bridge/pom.xml test`: PASS, 13 tests.
- `mvn -f waterfall-bridge/pom.xml package -DskipTests`: PASS, bridge jar built with no default deploy copy.
- `mvn -f waterfall-bridge/pom.xml package -DskipTests "-Dbridge.deploy.dir=F:/mcplugins/LmCore-v2/waterfall-bridge/target/proxy-plugins-smoke-final"`: PASS, copied to temp proxy plugin dir and temp dir cleaned.
- `powershell -NoProfile -ExecutionPolicy Bypass -File "scripts/Invoke-WaterfallBridgeSmoke.ps1" -SkipBuild -DryRun -PlayerName Bot -TargetServer cell-03`: PASS, checklist includes `lmcorebridge status`.
- `git diff --check`: PASS with LF/CRLF warnings only.

## Final Decision

PASS for code-level, package-level, and current Lightfall runtime compatibility evidence in this sprint. This supports the tested Lightfall jar plus `LmCoreWaterfallBridge` artifact, not all BC forks or user proxy plugins; user-specific proxy plugin coexistence still needs a dedicated smoke when the plugin jar/config is available.

## Historical Note

The previous `lmcore-refactor-p1-p2` workflow completed on 2026-05-10 with PASS for the PlayerState, Command, and Database internal refactor. That history is preserved in `knowledge/tasks/current-task.md` and earlier timeline entries; this file now tracks the active 1.20.1 / Lightfall compatibility sprint.
