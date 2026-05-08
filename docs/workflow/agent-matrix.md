# Agent Matrix

## Roles

| Role | Owner | Responsibility |
| --- | --- | --- |
| Planner | Codex main thread | Keep contracts, scope, task order, and stop rules current. |
| Generator: PlayerState | Worker or main thread | Modify only `internal/playerstate` and related tests. |
| Generator: Command | Worker or main thread | Modify only `command`, command wiring in `LmCorePlugin`, and related tests. |
| Generator: Database | Worker or main thread | Modify only `internal/database` and related tests. |
| Evaluator | Codex main thread | Review diffs, run required commands, and decide PASS/FAIL/BLOCKED. |

## Execution Order

1. PlayerState
2. Command
3. Database

Workers may be used only on disjoint ownership areas. The main thread owns final integration and contract compliance.

## Shared Constraints

- Workers are not alone in the codebase and must not revert unrelated edits.
- Workers must not modify denied paths.
- Workers must report changed files, commands run, and remaining risks.
- A worker report is not accepted as PASS evidence until the Evaluator reviews the actual diff and runs the agreed checks.
