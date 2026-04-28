---
title: Project Map
type: project-map
repo: LmCore-v2
last_verified: 2026-04-15
---

# 项目定位
LM 系列公共核心库或插件，包含 AI、聊天捕获和通用 API。

# 关键目录
- `src/main/java`
- `src/main/resources`
- `waterfall-bridge`

# 关键文件
- `pom.xml`
- `README.md`
- `CLAUDE.md`
- `src/main/resources/plugin.yml`

# 关注点
- `作为公共核心模块，修改 API、共享服务或桥接层时要额外评估下游插件影响。`
- `纯接口、实现层和平台适配层应分离，避免公共模块过度依赖具体插件实现。`

# 建议追踪顺序
1. 先看入口类、命令类、监听器和配置文件
2. 再看服务层、缓存层、持久化和第三方适配层
3. 最后检查构建脚本、文档和部署相关说明
