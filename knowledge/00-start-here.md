---
title: Start Here
type: index
repo: LmCore-v2
last_verified: 2026-06-22
---

# 一句话说明
LM 系列公共核心库或插件，包含 AI、聊天捕获和通用 API。

# 推荐阅读顺序
1. `knowledge/05-current-focus.md`
2. `knowledge/tasks/current-task.md`
3. `docs/workflow/status.md`
4. `knowledge/03-build-and-verify.md`
5. `knowledge/01-project-map.md`
6. `knowledge/02-dev-rules.md`
7. `knowledge/11-runtime-extension-contract.md`
8. `knowledge/12-runtime-execution-module.md`
9. `knowledge/13-compatibility-1.20.1-plan.md`
10. `knowledge/06-ai-runtime-notes.md`
11. `knowledge/07-player-state-v2-plan.md`
12. `knowledge/08-player-state-v2-hardening-plan.md`
13. `knowledge/09-player-state-integration-contract.md`
14. `knowledge/10-player-state-v2-rollout-checklist.md`
15. `knowledge/tasks/timeline.md`

# 当前项目关键目录
- `src/main/java`
- `src/main/resources`
- `waterfall-bridge`

# 当前项目关键文件
- `pom.xml`
- `README.md`
- `CLAUDE.md`
- `src/main/resources/plugin.yml`

# 默认构建方式
- 构建工具：Maven
- `mvn compile`
- `mvn package`

# 当前默认主线提示
- 当前仓库默认语境已经不是 4 月那版“PlayerState V2 规划/重构仓”。
- 新会话应优先把 `knowledge/05-current-focus.md` 与 `knowledge/tasks/current-task.md` 当作事实源，理解当前已经并行承载：
  - PlayerState V2 多服样本与 release smoke
  - runtime / execution / item / redis / diagnostics 公共能力
  - 1.20.1 / Lightfall 单 jar 双版本兼容基线
- `docs/workflow/status.md` 现在更像当前 1.20.1 / Lightfall 迁移门禁和验证摘要，而不只是历史记录。

# 修改前先确认
- 这次改动是否会影响命令、监听器、配置、持久化或第三方插件适配
- 是否需要同步 README、配置示例或知识库记录
- 是否涉及高风险逻辑，例如玩家数据、经济、强化、世界管理、缓存或异步任务
