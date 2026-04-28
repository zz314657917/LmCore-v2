# AGENTS.md

本文件面向接手 `LmCore` 仓库的 AI Agent / 自动化编码助手，用于快速理解项目结构、常用命令和高风险位置。

## 项目概览

LM 系列公共核心库或插件，包含 AI、聊天捕获和通用 API。

关键目录：
- `src/main/java`
- `src/main/resources`
- `waterfall-bridge`

关键文件：
- `pom.xml`
- `README.md`
- `CLAUDE.md`
- `src/main/resources/plugin.yml`

当前重点关注：
- `作为公共核心模块，修改 API、共享服务或桥接层时要额外评估下游插件影响。`
- `纯接口、实现层和平台适配层应分离，避免公共模块过度依赖具体插件实现。`

## 常用命令

构建工具：Maven

- `mvn compile`
- `mvn package`

构建产物通常位于：
- `target/`

## AI 知识库约定

本仓库已使用 `knowledge/` 作为 AI 可读知识库，新会话默认先阅读：

1. `knowledge/00-start-here.md`
2. `knowledge/01-project-map.md`
3. `knowledge/02-dev-rules.md`
4. `knowledge/03-build-and-verify.md`
5. `knowledge/05-current-focus.md`
6. `knowledge/tasks/current-task.md`
7. `knowledge/tasks/timeline.md`

当本次修改形成稳定结论、固定模式、已确认踩坑或重要设计取舍时，应回写到 `knowledge/`，而不是只留在对话历史中。
不要把大段知识正文继续堆到 `AGENTS.md`；`AGENTS.md` 保持入口、约束和索引，细节放入知识库。
