---
title: Player State V2 Integration Contract
type: contract
repo: LmCore-v2
last_verified: 2026-04-28
---

# 目标

本文档给依赖 `LmCore` 玩家状态同步的业务插件使用。V2 的安全边界是 `session_id + lease_epoch + revision + transfer intent`，业务插件只负责注册自己的 `PlayerStateStore` 和按合同读写本地 snapshot，不直接接管跨服协调。

当前稳定规则：后续业务插件接入玩家状态同步时优先使用 `LmCore PlayerState V2`，不要再新增 V1 接入。仍在 V1 上的插件按 legacy 处理，只做必要维护；一旦涉及跨服一致性、玩家态迁移或新业务状态，应按本文档迁移到 V2。

# 必须遵守

- 每个业务状态必须注册独立且稳定的 `stateKey`，例如 `skill-upgrade-levels`；上线后不要随意改名，否则会变成一套新数据。
- 读取玩家状态前必须先调用 `PlayerStateHandle.ensureLoaded(playerId)`，只有返回 `READY` 才能继续读取 `snapshot(playerId)`。
- 修改状态时先基于当前 snapshot 生成新对象或防御性副本，再调用 `setSnapshot(playerId, newSnapshot)`，最后通过 `save(playerId)` 或交给断线/转服释放链路保存。
- `PlayerStateStore.load(Connection, UUID)` 和 `replace(Connection, UUID, T)` 使用的是 LmCore 管理的事务连接；业务插件不能在里面 `commit`、`rollback`、`close` 连接，也不要开启新连接绕过同一事务。
- `replace` 必须写入完整快照，而不是只写增量；V2 的 revision 校验按“整份 snapshot 已确认写入”理解。
- `DATA_NOT_READY`、`STALE_SESSION`、`STALE_REVISION`、`FAILED` 都是硬失败。业务层不能把它们当成功继续发奖励、扣货币、发放物品或覆盖缓存。
- Bukkit 主线程不能等待未完成的 `flush`、`flushAll`、`release`。这些 API 在主线程遇到 pending 任务会 fail-fast 返回 `false`；业务插件需要异步调度或依赖 LmCore 的转服/断线释放链路。
- 一个玩家同时存在多个 `PlayerStateHandle` 是合法场景。同一次代理转服会为每个 `pluginKey/stateKey` 创建独立 transfer intent；业务插件不能假设“一个玩家只有一个状态表”。
- 不要直接写 `lmcore_player_state_session`、`lmcore_player_state_revision`、`lmcore_player_state_transfer` 三张协调表。只允许通过 `/lmcore playerstate ...` 诊断命令或只读脚本观察。

# 推荐接入流程

1. 定义 snapshot 类型，避免把 Bukkit 对象、Player 实例、Inventory 实例或不可序列化运行时对象放进 snapshot。
2. 实现 `PlayerStateStore<T>`，`load` 在无数据时返回默认 snapshot，`replace` 在同一事务内完成完整写入。
3. 在插件 `onEnable` 注册 handle：

```java
PlayerStateHandle<MySnapshot> handle = LmCoreApi.require().playerStates().register(
        plugin,
        new MyPlayerStateStore(),
        new PlayerStateSyncOptions("my-state-key", true, true, 3000L)
);
```

4. 玩家加入、首次打开界面或业务首次访问时调用 `ensureLoaded(playerId)`，不要在还没 `READY` 时读默认缓存冒充真实数据。
5. 业务修改后调用 `setSnapshot` 标记 dirty；关键业务可立即异步 `save`，普通状态可等断线或转服释放。
6. 玩家退出时优先调用 `release(playerId, true, timeoutMillis)` 或由统一退出监听调用 `releaseAll(playerId, true, timeoutMillis)`；如果返回 `false`，不要清掉业务侧最后可恢复的本地状态。

# 失败态处理

| 返回值 | 含义 | 业务处理 |
| --- | --- | --- |
| `PlayerStateLoadState.READY` | 当前服持有有效 session，本地 snapshot 可读写 | 正常执行业务 |
| `PlayerStateLoadState.FAILED` | 数据库、handoff 或转服准备失败 | 阻止本次业务操作，提示稍后重试，保留诊断日志 |
| `PlayerStateLoadState.STALE` | 本服 session 已被接管或 revision 已过期 | 停止写入旧 snapshot，重新加载或等待玩家重连 |
| `PlayerStateSaveResult.SUCCESS` | dirty snapshot 已确认写入 | 可继续业务提交 |
| `PlayerStateSaveResult.NO_CHANGES` | 没有 dirty 变更 | 可视为保存成功 |
| `PlayerStateSaveResult.DATA_NOT_READY` | 还没完成加载或状态不可保存 | 业务操作失败，不发奖励、不扣款 |
| `PlayerStateSaveResult.STALE_SESSION` | session 已不是本服持有 | 业务操作失败，停止使用本地 snapshot |
| `PlayerStateSaveResult.STALE_REVISION` | 数据 revision 已被其他会话推进 | 业务操作失败，重新加载后再判断 |
| `PlayerStateSaveResult.FAILED` | SQL 或 store 写入失败 | 业务操作失败，记录错误并提示稍后重试 |

# 禁止模式

- 不要在 `PlayerJoinEvent` 主线程里同步等待 `ensureLoaded().get()`，应异步加载，界面或业务入口检查 `loadState`。
- 不要在菜单点击、经济扣款、技能升级、抽奖开奖等主线程事件里同步等待慢 SQL。
- 不要在 `PlayerStateStore.replace` 里只更新一部分表，然后依赖别的异步任务补完剩余数据。
- 不要把 `STALE_*` 当成“本地缓存还能用”；它表示当前服已经不能再写这份 snapshot。
- 不要用 MySQL `GET_LOCK`、长事务行锁或手动删 session 作为业务插件兜底方案；跨服协调由 LmCore V2 统一处理。

# 不适合接入 PlayerState V2 的场景

数据库插件不等于都要接入 PlayerState V2。以下数据应继续以业务数据库、Redis 事件或外部系统作为真相源，不要迁入玩家状态 snapshot：

- 审计、日志、告警、AI 摘要、聊天消息、好友关系、订单、销量、全局限购、发货记录、未回答问题、知识库条目等共享业务数据。
- 需要全局原子更新、可追溯流水、跨玩家聚合查询或长期审计的表。
- 只服务当前 UI 的临时页面、购买 token、GUI 打开状态、presence 投影、目录展示状态等短生命周期运行态。

2026-04-28 顺序复核结论：`LmAiSupport`、`LmAuditWatch`、`LmPlayerTalent`、`Lmshop`、`LmWeChat`、`xchat` 当前都不应为了“有数据库”而强行接入 PlayerState V2。其中 `LmAiSupport` 是知识库/未回答问题/日志；`LmAuditWatch` 是审计流水；`LmPlayerTalent` 主要是物品天赋 GUI 与支付；`Lmshop` 是订单、销量、限购和 token；`LmWeChat` 已采用 MySQL 真相源 + Redis 即时同步；`xchat` 是无状态玩家目录。

# 下游插件 smoke 清单

每个接入插件至少覆盖以下场景：

- 正常登录后首次访问业务数据，`ensureLoaded` 返回 `READY`，读取到数据库已有值。
- 修改状态后立即跨服，source prepare 成功，target 读取到新值。
- 快速连续跨服或重复点击跨服命令，不能出现旧值覆盖新值。
- source prepare 超时或失败时，代理阻止转服，业务侧不丢本服 dirty snapshot。
- 玩家断线保存，`release(..., true, timeout)` 成功后数据库有最终值。
- 数据库不可用或 SQL 超时时，业务操作 fail-closed，不发放不可回滚收益。

# 运维检查

- `/lmcore status` 应没有 `SQL_TIMEOUT_DISABLED`、`WORKER_QUEUE_NEAR_FULL`、`OPEN_TRANSFER_OLDEST_MS` 长时间升高、`PROXY_BARRIER_*` 风险。
- `/lmcore playerstate status <玩家|UUID>` 用于确认每个 handle 的本地状态、session owner、`lease_epoch` 和 `transfer_id`。
- `/lmcore playerstate transfers <玩家|UUID>` 用于确认最近转服 intent 是否停在 `REQUESTED`、`TRANSFER_READY`、`COMMITTED`、`FAILED` 或 `EXPIRED`。
- `/lmcore playerstate schema` 用于上线前检查三张协调表列和主键是否符合 V2。

# 迁移建议

先迁移低风险、可重复恢复的数据，例如等级、任务进度或统计值。经济扣款、抽奖发奖、稀有物品发放这类不可逆业务必须在 `save` 成功或状态 `READY` 可确认后再提交最终效果；如果业务本身没有补偿机制，不应第一批接入。
