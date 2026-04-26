---
title: Player State V2 Plan
type: design
repo: LmCore-v2
last_verified: 2026-04-26
---

# 目标

V2 要解决 V1 仍然难以彻底规避的跨服时间差问题：代理超时取消、source 后台 JDBC 迟到、target 抢先加载、第三台服错误接管。核心方案是 `lease_epoch` fencing 与 transfer intent，而不是继续增加长事务锁。

# 核心机制

- `lease_epoch`：每次 session 被接管时递增。所有 `save`、`touch`、`release`、heartbeat 都必须带 `session_id + lease_epoch` 条件；旧服迟到任务只能更新 0 行。
- transfer intent：代理转服前创建/发送 `transfer_id`，source prepare 成功后把 session 标记为 `TRANSFER_READY`，target 只能消费指向自己的 intent。
- source prepare：保存 dirty snapshot，确认所有 handle 都可交接，成功后不删除 session。
- target consume：用 `transfer_id + lease_epoch` 原子接管 session，递增 epoch，再加载业务数据。

# 数据模型

`lmcore_player_state_session` 增加：

- `lease_epoch BIGINT NOT NULL DEFAULT 0`
- `transfer_id VARCHAR(36)`

新增 `lmcore_player_state_transfer`：

- `plugin_key VARCHAR(64) NOT NULL`
- `state_key VARCHAR(64) NOT NULL`
- `transfer_id VARCHAR(36) NOT NULL`
- `player_uuid VARCHAR(36) NOT NULL`
- `source_server_id VARCHAR(64) NOT NULL`
- `target_server_id VARCHAR(64) NOT NULL`
- `state VARCHAR(24) NOT NULL`
- `fencing_token VARCHAR(64) NOT NULL`
- `requested_at BIGINT NOT NULL`
- `deadline_at BIGINT NOT NULL`
- `prepared_at BIGINT`
- `committed_at BIGINT`
- `error_code VARCHAR(64)`

实际主键为 `(plugin_key, state_key, transfer_id)`。同一次代理 transfer 会复用同一个 `transfer_id`，但每个 `PlayerStateHandle` 必须有独立 intent 行，否则第一个 handle 提交后会让后续 handle 误判 `TRANSFER_NOT_READY`。

# 阶段计划

## Phase 1: lease_epoch fencing

- 状态：已实现，2026-04-26 验证通过。
- 建表包含 `lease_epoch`。
- 旧表自动补列。
- `Entry` 与 `SessionRow` 记录 epoch。
- `tryAcquireSession` 接管时递增 epoch。
- `touchSession`、`heartbeatNow`、`releaseNow` 带 epoch 条件。
- `saveNow` 校验 session 与 epoch，成功保存后保留当前 epoch。
- 已验证旧 source 在 target 接管后无法继续 save、heartbeat 或 release 掉新 session。

## Phase 2: transfer intent table

- 状态：已实现，2026-04-26 验证通过；已补旧 `transfer_id` 单列主键表到 scoped 主键的迁移。
- 新增 intent 表 DDL 与内部模型。
- 支持 create/read/update intent。
- 支持过期 intent 标记，不直接物理删除。
- 当前只提供内部 JDBC store 与表结构，尚未接入 Bukkit source prepare 或 Waterfall 协议。

## Phase 3: source prepare

- 状态：已实现，2026-04-26 验证通过。
- Bukkit 屏障请求转入 prepare 模式。
- dirty 保存失败则 transfer fail-closed。
- prepare 成功后标记 session `TRANSFER_READY`。
- prepare 成功后不删除数据库 session；源服本地 entry 移除，避免继续写旧快照。
- prepare 失败会把 intent 标记为 `FAILED`，并回滚已标记的 session 到 `READY`。

## Phase 4: target consume

- 状态：已实现，2026-04-26 验证通过。
- target load 检测 `TRANSFER_READY`。
- 只消费目标为本服的 intent。
- 原子接管并递增 `lease_epoch`。
- 业务快照加载、session 标记 `READY`、intent 标记 `COMMITTED` 在同一事务内完成。
- 错误目标服会 fail-closed，不等待 handoff、不接管、不破坏原 intent。
- 过期 intent 会标记为 `EXPIRED`，目标服不接管。

## Phase 5: bridge protocol intent mode

- 状态：已实现，2026-04-26 验证通过。
- Waterfall/Bukkit 协议增加 `transferId`、`fencingToken`、`deadlineAt`。
- 保留协议版本号 `2`，新增 `prepare-transfer-intent` 操作，避免再次出现 Bukkit/Waterfall 版本号分裂。
- 新操作的 HMAC 覆盖 `requestId`、`transferId`、`fencingToken`、玩家、source、target、`requestedAt`、`deadlineAt` 和 timeout。
- Bukkit 侧仍可读取旧 `prepare-transfer`，旧请求会把 `requestId` 兼容映射为 `transferId`/`fencingToken`。
- Waterfall 侧新请求会生成独立 `transferId` 与 `fencingToken`，source prepare 会把 fencing token 写入 transfer intent。

## Phase 6: diagnostics and smoke

- 状态：编码已实现，真实 BC smoke 待本轮收尾验证。
- `/lmcore status` 输出 transfer intent 数量、最近错误和最近 reaper 结果。
- reaper 定期标记过期 transfer，并可通过 `player-state.transfer-reaper-interval-seconds` 控制。
- smoke 脚本覆盖 `cell-02 -> cell-03` 真实 bot 跨服，并已更新期望文案为 prepare intent。

# 不做

- 不引入新的后端 TCP server。
- 不把 Waterfall 强依赖 Redis。
- 不使用 MySQL `GET_LOCK` 或长事务行锁做主方案。
- 不在 V1 仓库继续写 V2 代码。
