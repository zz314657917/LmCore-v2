---
phase: done
qa_mode: plugin
current_sprint: lmcore-refactor-p1-p2
updated: 2026-05-10
---

# LmCore-v2 Refactor Workflow

## Goal

Refactor large internal services without changing public API, configuration, plugin descriptors, Waterfall bridge behavior, or local deploy behavior.

## Scope

- Sprint 1: `lmcore-refactor-playerstate`
- Sprint 2: `lmcore-refactor-command`
- Sprint 3: `lmcore-refactor-database`

## Global Stop Rules

- Do not modify `cc.mcstory.lmcore.api.*`.
- Do not modify `src/main/resources/config.yml`.
- Do not modify `src/main/resources/plugin.yml`.
- Do not modify `waterfall-bridge/`.
- Do not run `mvn package` as default QA because it copies jars into local test-server plugin directories.
- If a task changes behavior beyond internal structure, stop and return to Planner/Evaluator.

## Current State

- PASS. The three scoped sprints are implemented and reviewed in priority order: PlayerState, Command, Database.
- PlayerState delegates coordinator schema, operation queue, and coordinator-table SQL to package-private collaborators. `DefaultPlayerStateHandle` extraction remains deferred.
- Command handling keeps `LmCoreCommand` as the single `/lmcore` executor/tab completer and routes through `LmCoreCommandContext` plus subcommand classes.
- Database handling keeps `DefaultDatabaseService` as synchronized registry facade and splits profile settings, state, loader, and factory into package-private classes.
- Final QA passed:
  - `cmd.exe /d /s /c "mvn test"`
  - `cmd.exe /d /s /c "mvn -f waterfall-bridge/pom.xml test"`
  - `git diff --check`
- `mvn package` was intentionally not run in this workflow because package-phase deployment copies jars into local test-server plugin directories.
- Economy provider strategy and Execution step-handler strategy are intentionally deferred.

## 2026-05-10 Current Baseline

This workflow file now serves primarily as the accepted closeout for the `PlayerState -> Command -> Database` internal refactor pass.

- The repository's active baseline has already moved beyond pure internal refactoring.
- `knowledge/tasks/current-task.md` and `knowledge/05-current-focus.md` now also carry the stable runtime/API baseline: `ExpressionService` / `RuleService` / `ActionService`, `CostService` / `RewardService`, safe `ExecutionService`, and the current PlayerState V2 multi-server sample matrix.
- When resuming work, read this file as the historical workflow gate for that refactor round, not as the only current truth source.
