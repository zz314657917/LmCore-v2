# Task Contract: lmcore-refactor-database

## Role

Database implementation worker.

## Goal

Split profile parsing, state, loading, and Hikari factory responsibilities out of `DefaultDatabaseService` while keeping it as the synchronized registry facade.

## Allowed Paths

- `src/main/java/cc/mcstory/lmcore/internal/database/**`
- `src/test/java/cc/mcstory/lmcore/internal/database/**`

## Denied Paths

- `src/main/java/cc/mcstory/lmcore/api/**`
- `src/main/resources/config.yml`
- `src/main/resources/plugin.yml`
- `waterfall-bridge/**`
- Any command, playerstate, economy, or runtime package.

## Required Steps

1. Add characterization tests for existing reload/profile behavior before moving code.
2. Add package-private `DatabaseProfileSettings`.
3. Add package-private `DatabaseProfileState`.
4. Add package-private `DatabaseProfileLoader`.
5. Add package-private `DatabaseProfileFactory`.
6. Keep `ProfileView` and `ResolvedProfile` inside `DefaultDatabaseService`.

## Success Criteria

- `DefaultDatabaseService` keeps registry facade behavior.
- `reload()` remains synchronized.
- State publication remains volatile/safe.
- Unchanged usable pools are reused.
- Failed reload preserves old usable pools and closes failed new pools.
- Legacy configuration and default profile fallback behavior remain unchanged.

## Acceptance Commands

- `cmd.exe /d /s /c "mvn -Dtest=DefaultDatabaseServiceTest test"`

## Output

Report changed files, commands run, and behavior captured by new characterization tests.

## Stop Rules

Stop if the refactor requires config schema changes, public API changes, or changes to callers outside the database package.
