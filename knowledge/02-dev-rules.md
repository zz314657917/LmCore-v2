---
title: Dev Rules
type: rules
last_verified: 2026-04-28
---

# 通用规则
- 先读相关模块和知识库入口，再做修改，不做无关重构
- 不回滚用户已有改动
- 不提交构建产物，除非任务明确要求
- 不硬编码密钥、token、私有地址或生产凭据
- 修改用户可见行为时，检查是否需要同步 README、配置示例和知识库

# Java / Minecraft 插件规则
- 优先保持 Java 8 / Spigot/Paper/Bukkit 兼容，除非项目自身明确要求更高版本
- 不要在异步线程直接调用 Bukkit API
- 玩家身份优先使用 UUID，不要依赖玩家名
- 配置变更必须兼容旧配置缺失字段并提供默认值
- `LmCore` 的 `ai.*` 只负责通用接口参数；业务插件自己的 AI 人格或 `systemPrompt` 由业务插件配置维护
- 新的玩家状态同步和跨服一致性接入默认使用 `LmCore PlayerState V2`；不要再新增 V1 接入，已有 V1 代码只作为 legacy 维护并优先规划迁移到 V2。
- 多服身份信息统一由 `ServerIdentityService` 提供；`serverId` 表示具体子服，`serverGroup` 表示业务分组，`serverDisplayName` 只做人类可读展示名
- 需要从 BC/Waterfall 侧统一识别子服分组时，应在 `lm-core-waterfall-bridge` 的配置中按“业务分组 -> 子服列表”配置，并通过桥接协议返回给后端 LmCore
- 外部插件依赖如 PlaceholderAPI、Vault、MythicMobs、Germ 等要支持判空和降级处理

# 解耦与单一职责
- 插件入口类只负责生命周期协调，不承载复杂业务
- 监听器、命令处理器、定时任务类主要负责接入、校验和调度，核心业务下沉到服务层
- 配置读取、缓存管理、业务规则、持久化、第三方集成应尽量分层
- 外部插件调用集中在 hook、adapter、integration 层，避免散落在业务代码中
- 避免滥用静态全局状态、跨模块共享 Map 和到处传递主插件实例

# 设计判断原则
- 一个类如果同时负责事件接收、业务计算、存储和第三方调用，通常职责过多
- 一个改动如果必须同时改很多看似无关的类，优先检查模块边界和耦合是否过高
- 能从 Bukkit API 中抽离的纯业务逻辑，优先抽离，便于测试和复用
