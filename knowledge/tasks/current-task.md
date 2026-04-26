---
title: Current Task
type: task
status: phase3-implemented
last_verified: 2026-04-26
---

# 当前目标

`LmCore-v2` 是从 `F:/mcplugins/LmCore` 当前工作区拆出的独立 V2 仓库。后续玩家状态跨服一致性重构只在本仓库继续，不再在 V1 仓库内追加 V2 改动。

# V2 设计方向

- 保留 V1 已修复基线：duplicate SQL 区分、load 后 session 校验、reload 换库建表、主线程 fail-fast、HMAC 转服请求、Waterfall ack 来源校验、release timeout deadline、多 worker 与 SQL query timeout。
- V2 主目标是把跨服交接从“源服 release 后代理放行”升级为“source prepare + DB transfer intent + target fencing 接管”。
- 不使用 MySQL 长事务锁或 `GET_LOCK` 作为主方案；继续采用短事务、逻辑租约和乐观校验。
- Redis 继续作为通知/加速层，数据库中的 session、revision、transfer intent 才是事实源。

# 实施顺序

1. Phase 1：为 `lmcore_player_state_session` 引入 `lease_epoch`，所有 save/touch/release/load 确认都带 epoch fencing。
2. Phase 2：新增 `lmcore_player_state_transfer` intent 表，记录 transfer 生命周期。
3. Phase 3：Bukkit source 侧新增 prepare transfer，dirty 保存成功后标记 `TRANSFER_READY`，不提前删除 session。
4. Phase 4：target load 消费 transfer intent，原子递增 `lease_epoch` 并接管 session。
5. Phase 5：Waterfall/Bukkit plugin message 协议升级到 intent mode，保留 HMAC 和 source sender 校验。
6. Phase 6：补 transfer reaper、诊断输出、配置项和 BC smoke 验证。

# 当前状态

Phase 1 `lease_epoch` fencing、Phase 2 `transfer intent` 表和内部 JDBC store、Phase 3 source prepare 都已实现并通过测试。Phase 1 实施计划保留在：

- `docs/superpowers/plans/2026-04-26-player-state-lease-epoch.md`

Phase 3 已把 Bukkit source 屏障从直接 `releaseAll` 切到 `prepareTransfer`。prepare 成功会保存 dirty snapshot、标记 session `TRANSFER_READY`、写入 `transfer_id`，并移除源服本地 entry；prepare 失败会标记 intent `FAILED` 并回滚已标记 session。

# Phase 1 关键验收

- 新库建表直接包含 `lease_epoch BIGINT NOT NULL DEFAULT 0`：已完成。
- 旧库自动补 `lease_epoch` 列，重复列异常安全忽略：已完成。
- target 接管 source session 时 `lease_epoch` 单调递增：已完成。
- source 旧 entry 在 target 接管后执行 `save` 返回 `STALE_SESSION`，不写业务表：已完成。
- source 旧 entry 在 target 接管后执行 `heartbeat` 标记 `STALE`：已完成。
- source 旧 entry 在 target 接管后执行 `release` 返回 `false`，不能删除 target session：已完成。

# 验证记录

- `mvn "-Dtest=DefaultPlayerStateSyncServiceTest" test`：通过，28 tests。
- `mvn test`：通过，44 tests。
- `mvn -f waterfall-bridge/pom.xml test`：通过，9 tests。
- `mvn "-Dtest=PlayerStateTransferIntentStoreTest" test`：通过，3 tests。
- `mvn "-Dtest=DefaultPlayerStateSyncServiceTest#coordinatorCreatesTransferIntentTable" test`：通过，1 test。
- `mvn "-Dtest=DefaultPlayerStateSyncServiceTest#prepareTransferFlushesDirtySnapshotAndKeepsSessionForTarget+prepareTransferFailsClosedWhenDirtySaveFails" test`：通过，2 tests。

# 下一步

进入 Phase 4：target load 消费 transfer intent，只允许目标服用 `transfer_id + lease_epoch` 原子接管 session。继续保持 V2 改动只落在 `F:/mcplugins/LmCore-v2`。
