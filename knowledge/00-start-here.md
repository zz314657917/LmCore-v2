---
title: Start Here
type: index
repo: LmCore-v2
last_verified: 2026-04-27
---

# 一句话说明
LM 系列公共核心库或插件，包含 AI、聊天捕获和通用 API。

# 推荐阅读顺序
1. `knowledge/01-project-map.md`
2. `knowledge/02-dev-rules.md`
3. `knowledge/03-build-and-verify.md`
4. `knowledge/05-current-focus.md`
5. `knowledge/06-ai-runtime-notes.md`
6. `knowledge/07-player-state-v2-plan.md`
7. `knowledge/08-player-state-v2-hardening-plan.md`
8. `knowledge/09-player-state-integration-contract.md`
9. `knowledge/10-player-state-v2-rollout-checklist.md`
10. `knowledge/11-runtime-extension-contract.md`
11. `knowledge/12-runtime-execution-module.md`
12. `knowledge/tasks/current-task.md`
13. `knowledge/tasks/timeline.md`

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

# 修改前先确认
- 这次改动是否会影响命令、监听器、配置、持久化或第三方插件适配
- 是否需要同步 README、配置示例或知识库记录
- 是否涉及高风险逻辑，例如玩家数据、经济、强化、世界管理、缓存或异步任务
