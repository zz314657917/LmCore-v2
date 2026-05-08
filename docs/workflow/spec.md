# LmCore-v2 P1/P2 Internal Refactor Spec

## Summary

This workflow reduces the size and responsibility of three internal implementation areas while preserving the existing public and runtime contracts.

## Non-Goals

- No public API changes.
- No configuration or plugin descriptor changes.
- No new feature behavior.
- No deployment/package workflow changes.
- No Economy or ExecutionService strategy refactor in this sprint.

## Required Outcomes

- `DefaultPlayerStateSyncService` delegates coordinator schema, operation queue, and coordinator-table SQL concerns to internal collaborators.
- `LmCoreCommand` remains the single `/lmcore` executor/tab completer but routes subcommands through smaller command handlers and a context object.
- `DefaultDatabaseService` remains the registry facade while profile settings/loading/factory/state concerns are split into package-private internal classes.

## Behavioral Invariants

- PlayerState keeps same-player serial execution and different-player parallelism.
- PlayerState operations still fail fast from the Bukkit primary thread where the current code requires it.
- PlayerState transfer, lease, dirty, schema-cache, and reaper semantics remain unchanged.
- `/lmcore` permission, help, unknown command behavior, async callbacks, and tab completion remain unchanged.
- Database reload keeps unchanged usable pools and preserves fallback/state messages.

## Verification

Targeted tests must pass after each sprint. Final verification must include:

- `cmd.exe /d /s /c "mvn test"`
- `cmd.exe /d /s /c "mvn -f waterfall-bridge/pom.xml test"`
- `git diff --check`
