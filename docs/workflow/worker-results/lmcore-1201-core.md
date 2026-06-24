### DONE: lmcore-1201-core

## changed files
- `src/main/java/cc/mcstory/lmcore/internal/compat/RuntimeCompatibilityStatus.java`
- `src/main/java/cc/mcstory/lmcore/command/StatusCommand.java`
- `src/main/java/cc/mcstory/lmcore/internal/diagnostics/DefaultDiagnosticsService.java`
- `src/test/java/cc/mcstory/lmcore/internal/compat/RuntimeCompatibilityStatusTest.java`
- `src/test/java/cc/mcstory/lmcore/command/LmCoreCommandTest.java`
- `docs/workflow/worker-results/lmcore-1201-core.md`

## commands run
- `mvn -Dtest=RuntimeCompatibilityStatusTest,LmCoreCommandTest test`
  - PowerShell parsed the unquoted comma in `-Dtest=...,...` as syntax and did not start Maven.
- `mvn "-Dtest=RuntimeCompatibilityStatusTest,LmCoreCommandTest" test`
- `mvn test`
- `git diff --check`

## test output
- `mvn "-Dtest=RuntimeCompatibilityStatusTest,LmCoreCommandTest" test`: BUILD SUCCESS, 18 tests run, 0 failures, 0 errors, 0 skipped.
- `mvn test`: BUILD SUCCESS, 125 tests run, 0 failures, 0 errors, 0 skipped.
- `git diff --check`: exit code 0. Git reported line-ending warnings for existing modified files, but no whitespace errors.

## implementation notes
- Extended `RuntimeCompatibilityStatus` so `/lmcore status` and `/lmcore deps` expose:
  - Java runtime major and readiness (`java17-plus`, `java8-to-16`, `unsupported`, or `unknown`).
  - Java 8 bytecode target plus explicit Java 17+ loadability.
  - Single-jar dual-version strategy and reserved split artifact status.
  - Bukkit mode (`legacy`, `modern`, or `unknown`) beside existing legacy/modern booleans.
  - Proxy bridge identity readiness from existing `ServerIdentityService.statusMessage()`.
  - Proxy bridge player-directory readiness from existing `PlayerDirectoryService.statusMessage()`.
- No `waterfall-bridge/**`, `knowledge/**`, global memories, config, database migration, or public API contract was changed.
- The implementation uses existing status strings and Java 8-compatible source only.

## risks
- Bridge readiness is diagnostic-only and inferred from current status message text. If those messages change later, readiness formatting may need a test-backed update.
- This worker did not run a live 1.20.1 / Lightfall server smoke; runtime behavior remains covered by existing command/test output and should be rechecked in the final QA matrix when resources are available.
- The repository had pre-existing uncommitted changes outside this worker's allowed implementation files. They were not reverted or modified by this task except for the allowed worker result path.

## knowledge_candidates
- Runtime compatibility diagnostics can safely be centralized in `RuntimeCompatibilityStatus` and reused by both `/lmcore status` and `/lmcore deps`; this keeps Java runtime, bytecode, Bukkit mode, single-jar strategy, and bridge readiness wording consistent.
- On Windows PowerShell, Maven properties containing commas should be quoted, for example `mvn "-Dtest=RuntimeCompatibilityStatusTest,LmCoreCommandTest" test`.
