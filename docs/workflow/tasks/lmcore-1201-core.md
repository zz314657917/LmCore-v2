---
task_id: lmcore-1201-core
role: Generator: Core 1.20.1
status: approved
owner: worker
---

# Task Contract

## Task ID
lmcore-1201-core

## Role
你是 P/G/E 流程里的 Generator worker，负责 Bukkit 本体 1.20.1 兼容小步开发。只执行本 contract，不做架构裁决，不扩大范围。

## Goal
改进 `LmCore` Bukkit 端 1.20.1 兼容可观测性和验收入口，让 `/lmcore status`、`/lmcore deps` 或相关单测更容易证明当前 jar 是 Java 8 bytecode、运行在 Java 17、并保持单 jar 双版本策略。

## Success Criteria
- 保持现有单 jar 双版本策略，不引入 Java 17-only 源码或依赖。
- 只在 Bukkit 本体侧增加低风险诊断、格式化、测试或脚本入口；不改变业务 API 合同。
- 新增或更新的测试能覆盖新增格式化/诊断逻辑。
- 不修改 `waterfall-bridge/**`。

## Context
- Repo: `F:/mcplugins/LmCore-v2`
- Read first: `docs/workflow/status.md`, `docs/workflow/spec.md`, `knowledge/13-compatibility-1.20.1-plan.md`
- Current baseline already includes `RuntimeCompatibilityStatus`, `/lmcore status` 的“运行兼容”分区，以及 `/lmcore deps` 的 `Runtime compatibility` 行。

## Allowed Paths
- `src/main/java/**`
- `src/test/java/**`
- `src/main/resources/**`
- `scripts/**`
- `docs/workflow/worker-results/**`

## Denied Paths
- `waterfall-bridge/**`
- `knowledge/**`
- `docs/workflow/tasks/lmcore-1201-lightfall-bridge.md`
- `C:/Users/Administrator/.codex/memories/**`
- 未在 Allowed Paths 中列出的架构入口、数据库迁移和生产配置。

## Constraints
- 你不是单独在代码库中工作；不要回滚或覆盖现有 2026-06-21 兼容改动。
- 保持最小改动，不做无关重构或格式化。
- 遵循现有命令、service、formatter 和测试风格。
- 不提交密钥、密码、token 或本机私有配置值。

## Acceptance Commands
```powershell
mvn -Dtest=RuntimeCompatibilityStatusTest,LmCoreCommandTest test
mvn test
git diff --check
```

## Output
- 写 `docs/workflow/worker-results/lmcore-1201-core.md`。
- 第一行必须是 `### DONE: lmcore-1201-core`、`### BLOCKED: lmcore-1201-core` 或 `### FAILED: lmcore-1201-core`。
- 必须列出 changed files、commands run、test output、risks、knowledge_candidates。
- 不允许直接写长期知识库；只提交候选结论。

## Stop Rules
- 需要修改 `waterfall-bridge/**`、公共 API、数据库迁移、安全边界或未授权架构入口时停止。
- 需要 1.20.1-only 编译期 API 或 Java 17-only API 时停止并报告。
- 验收命令不可执行时说明原因，不伪造通过。

## Budget
- worker_mode: sub-agent
- max_budget_usd: n/a
