# Task Contract: lmcore-refactor-playerstate

## Role

PlayerState implementation worker.

## Goal

Shrink `DefaultPlayerStateSyncService` by moving internal coordinator concerns into focused package-private collaborators while preserving all PlayerState V2 behavior.

## Allowed Paths

- `src/main/java/cc/mcstory/lmcore/internal/playerstate/**`
- `src/test/java/cc/mcstory/lmcore/internal/playerstate/**`

## Denied Paths

- `src/main/java/cc/mcstory/lmcore/api/**`
- `src/main/resources/config.yml`
- `src/main/resources/plugin.yml`
- `waterfall-bridge/**`
- Any command, database, economy, or runtime package.

## Required Steps

1. Extract coordinator schema/DDL/inspection logic to `PlayerStateCoordinatorSchema`.
2. Extract player operation scheduling to `PlayerStateOperationQueue`.
3. Extract LmCore coordinator-table SQL session/revision/transfer operations to `PlayerStateSessionRepository`.
4. Do not extract the handle implementation in this sprint unless the Evaluator explicitly approves a follow-up contract.

## Success Criteria

- Public API is unchanged.
- Same-player operations remain serialized and different-player operations may run in parallel.
- Primary-thread fail-fast checks are preserved.
- Coordinator schema readiness remains service-scoped, not per handle.
- Dirty save, transfer fail-closed behavior, lease epoch fencing, and reaper behavior are unchanged.

## Acceptance Commands

- `cmd.exe /d /s /c "mvn -Dtest=DefaultPlayerStateSyncServiceTest test"`
- If transfer logic is touched: `cmd.exe /d /s /c "mvn -Dtest=DefaultPlayerStateSyncServiceTest,PlayerStateTransferMessagesTest test"`

## Output

Report changed files, commands run, and any behavior that was intentionally left in `DefaultPlayerStateSyncService`.

## Stop Rules

Stop if the refactor requires public API, config, plugin descriptor, Waterfall bridge, or downstream plugin changes.
