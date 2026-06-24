---
task_id: lmcore-1201-lightfall-bridge
role: Generator: Lightfall Bridge
status: approved
owner: worker
---

# Task Contract

## Task ID
lmcore-1201-lightfall-bridge

## Role
你是 P/G/E 流程里的 Generator worker，负责代理端 `LmCoreWaterfallBridge` 对 Lightfall/BC fork 的兼容小步开发。只执行本 contract，不做架构裁决，不扩大范围。

## Goal
改进 `waterfall-bridge` 对用户代理端 `F:/360下载/lightfall (1).jar` 的兼容可观测性、部署目标和验证入口，让管理员能区分 Waterfall/Bungee/Lightfall 环境，并避免把代理插件默认复制到 Bukkit 插件目录。

## Success Criteria
- 保持 Bungee/Waterfall API 兼容，不引入 Lightfall 专有编译期依赖。
- 在桥接插件启动日志或内部诊断中输出 proxy name/version，足以看出 Lightfall 运行环境。
- 修正或参数化 `waterfall-bridge` 的 package-phase deploy 目标，避免默认写入 Bukkit `plugins` 目录；不得删除现有构建能力。
- 如新增检测/格式化逻辑，补对应单测。
- 不修改 Bukkit 本体 `src/main/java/**`、`src/test/java/**` 或 `src/main/resources/**`。

## Context
- Repo: `F:/mcplugins/LmCore-v2`
- Read first: `docs/workflow/status.md`, `docs/workflow/spec.md`, `knowledge/13-compatibility-1.20.1-plan.md`
- Static inspection result for `F:/360下载/lightfall (1).jar`: manifest shows `Implementation-Version: git:lightfall-Bootstrap:1.20-R0.2-SNAPSHOT...`; jar contains `net.md_5.bungee.*`, `io.github.waterfallmc.waterfall.*`, and APIs used by the bridge.

## Allowed Paths
- `waterfall-bridge/**`
- `scripts/**` only if the script is bridge-specific and does not affect Bukkit runtime smoke
- `docs/workflow/worker-results/**`

## Denied Paths
- `src/main/java/**`
- `src/test/java/**`
- `src/main/resources/**`
- `knowledge/**`
- `docs/workflow/tasks/lmcore-1201-core.md`
- `C:/Users/Administrator/.codex/memories/**`
- 数据库迁移、生产配置或未授权架构入口。

## Constraints
- 你不是单独在代码库中工作；不要回滚或覆盖现有 2026-06-21 兼容改动。
- 保持最小改动，不做无关重构或格式化。
- 不新增 Lightfall-only compile dependency；通过标准 Bungee API 或反射/manifest 方式做可观测性。
- 不启动或修改生产代理；如果需要运行 Lightfall，先报告需要主线程协调。

## Acceptance Commands
```powershell
mvn -f waterfall-bridge/pom.xml test
mvn -f waterfall-bridge/pom.xml package -DskipTests
git diff --check
```

## Output
- 写 `docs/workflow/worker-results/lmcore-1201-lightfall-bridge.md`。
- 第一行必须是 `### DONE: lmcore-1201-lightfall-bridge`、`### BLOCKED: lmcore-1201-lightfall-bridge` 或 `### FAILED: lmcore-1201-lightfall-bridge`。
- 必须列出 changed files、commands run、test output、risks、knowledge_candidates。
- 不允许直接写长期知识库；只提交候选结论。

## Stop Rules
- 需要修改 Bukkit 本体源码、公共 API、数据库迁移、安全边界或生产代理配置时停止。
- 需要引入 Lightfall 专有编译依赖时停止并报告。
- 验收命令不可执行时说明原因，不伪造通过。

## Budget
- worker_mode: sub-agent
- max_budget_usd: n/a
