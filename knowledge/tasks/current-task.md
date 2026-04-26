---
title: Current Task
type: task
status: planning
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

# 当前下一步

从 Phase 1 开始实现 `lease_epoch` fencing。该阶段必须独立通过玩家状态测试，即使后续 transfer intent 暂停，也要能单独提升 V1 基线安全性。

# 关键验收

- 旧服后台迟到 `save` / `release` / `heartbeat` 在 `lease_epoch` 过期后不能覆盖或删除新 session。
- target 接管后 source 旧 entry 应进入 `STALE` 或返回 false，不继续对外宣称 READY。
- 旧库自动补 `lease_epoch` 列，新库建表直接包含该列。
- `mvn "-Dtest=DefaultPlayerStateSyncServiceTest" test` 通过。
- `mvn test` 与 `mvn -f waterfall-bridge/pom.xml test` 通过。
