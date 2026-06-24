# Agent Matrix

## Roles

| Role | Owner | Responsibility |
| --- | --- | --- |
| Planner | Codex main thread | Keep contracts, scope, task order, and stop rules current. |
| Generator: Core 1.20.1 | Worker | Improve Bukkit-side 1.20.1 compatibility observability and matrix hooks without touching `waterfall-bridge/**`. |
| Generator: Lightfall Bridge | Worker | Improve proxy-side Lightfall/BC compatibility, deploy targeting, and bridge diagnostics without touching Bukkit main plugin code. |
| Evaluator | Codex main thread | Review diffs, run required commands, and decide PASS/FAIL/BLOCKED. |

## Execution Order

1. Core and Lightfall Bridge may run in parallel because their write scopes are disjoint.
2. Evaluator integrates both results and owns final QA.

Workers may be used only on disjoint ownership areas. The main thread owns final integration and contract compliance.

## Shared Constraints

- Workers are not alone in the codebase and must not revert unrelated edits.
- Workers must not modify denied paths.
- Workers must report changed files, commands run, and remaining risks.
- A worker report is not accepted as PASS evidence until the Evaluator reviews the actual diff and runs the agreed checks.
- Workers must not write to `knowledge/**`; submit knowledge candidates in their report only.
