# LmCore-v2 1.20.1 / Lightfall Compatibility Spec

## Summary

This workflow advances LmCore's 1.20.1 compatibility from an initial Arclight command smoke toward a repeatable matrix that covers both the Bukkit-side plugin and the proxy-side bridge used by the user's Lightfall BC fork.

## Non-Goals

- No split into legacy / modern artifacts in this sprint.
- No Java 17 language features or Java 17-only library APIs.
- No broad rewrite of PlayerState, runtime, economy, or bridge protocol.
- No claim of full official 1.20.1 support until the full Phase 2 matrix passes.
- No secrets, real passwords, or production configs in repo files.

## Required Outcomes

- Bukkit-side status/diagnostics make the Java runtime, bytecode target, Bukkit version, and bridge readiness easier to verify on 1.20.1.
- Proxy-side bridge records enough proxy identity/version information to distinguish Waterfall/Bungee/Lightfall in logs or diagnostics.
- `waterfall-bridge` packaging/deploy behavior avoids implying that the proxy plugin belongs in a Bukkit plugin directory.
- Tests cover new compatibility formatting or detection behavior where feasible.

## Behavioral Invariants

- Existing `/lmcore` commands keep their current permissions and successful output shape, only adding compatibility diagnostics.
- Existing bridge protocol version and payload layout remain compatible.
- Existing PlayerState transfer barrier success / timeout behavior remains unchanged.
- Existing 1.12.2 build and tests remain green.

## Verification

Final verification should include:

- `mvn -Dtest=RuntimeCompatibilityStatusTest,LmCoreCommandTest test`
- `mvn test`
- `mvn -f waterfall-bridge/pom.xml test`
- `git diff --check`
- Runtime smoke where resources are available; otherwise document unverified runtime paths and the manual command sequence.
