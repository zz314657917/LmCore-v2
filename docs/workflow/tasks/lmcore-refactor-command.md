# Task Contract: lmcore-refactor-command

## Role

Command implementation worker.

## Goal

Turn `LmCoreCommand` into a thin router while keeping `/lmcore` as the only registered executor/tab completer.

## Allowed Paths

- `src/main/java/cc/mcstory/lmcore/command/**`
- `src/main/java/cc/mcstory/lmcore/LmCorePlugin.java`
- `src/test/java/cc/mcstory/lmcore/command/**`

## Denied Paths

- `src/main/java/cc/mcstory/lmcore/api/**`
- `src/main/resources/config.yml`
- `src/main/resources/plugin.yml`
- `waterfall-bridge/**`
- Any playerstate, database, economy, or runtime implementation outside existing command dependencies.

## Required Steps

1. Add `LmCoreCommandContext` for dependencies and shared helpers.
2. Keep `LmCoreCommand` as router and single Bukkit command entrypoint.
3. Extract `testdb`, `testai`, and `cleanlogs` handlers first.
4. Extract `item`, `runtime`, and `playerstate` handlers next.
5. Extract `status` and `deps` handlers last.

## Success Criteria

- `lmcore.admin` permission behavior is unchanged.
- Help and unknown-command responses are unchanged.
- Async command callbacks still send messages on the Bukkit primary thread where required.
- `runtime eval` and `item give` argument joining behavior is preserved.
- Tab completion is unchanged from the caller perspective.

## Acceptance Commands

- `cmd.exe /d /s /c "mvn -Dtest=LmCoreCommandTest,StatusConclusionFormatterTest,AiTestResultFormatterTest test"`

## Output

Report changed files, commands run, and any intentionally retained logic in `LmCoreCommand`.

## Stop Rules

Stop if the refactor requires `plugin.yml`, public API, config, or non-command service behavior changes.
