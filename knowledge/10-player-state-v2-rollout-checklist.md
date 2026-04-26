---
title: Player State V2 Rollout Checklist
type: checklist
repo: LmCore-v2
last_verified: 2026-04-26
---

# 目标

本文档用于把玩家状态 V2 从本地验证推进到测试服灰度。原则仍是 fail-closed：无法确认保存、prepare 或 target consume 时，宁可取消转服，不让旧 snapshot 覆盖新数据。

# 上线前硬门槛

- V2 改动只从 `F:/mcplugins/LmCore-v2` 构建，不从 V1 `F:/mcplugins/LmCore` 临时拷文件。
- Bukkit 与 Waterfall 两端都部署同一轮构建产物。
- 后端 `server.proxy-bridge.shared-secret` 和 Waterfall `listener.shared-secret` 都已配置，且不为空。
- 后端 `player-state.proxy-transfer-barrier.channel` 与 Waterfall `player-state-transfer-barrier.channel` 完全一致，默认 `LmCorePS`。
- `/lmcore status` 不出现 `PROXY_BARRIER_DISABLED`、`PROXY_BARRIER_SECRET_EMPTY`、`PROXY_BARRIER_NOT_ACTIVE`。
- `/lmcore status` 不长期出现 `SQL_TIMEOUT_DISABLED`、`WORKER_QUEUE_NEAR_FULL`、`OPEN_TRANSFER_OLDEST_MS`。
- `/lmcore playerstate schema` 输出三张协调表 `result=OK`；生产库升级前先备份。

# 推荐配置

后端 `plugins/LmCore/config.yml`：

```yaml
player-state:
  handoff-wait-ms: 5000
  session-lease-ms: 60000
  worker-threads: 2
  sql-query-timeout-seconds: 5
  schema-auto-migrate: true
  transfer-reaper-interval-seconds: 30
  disconnect-release-timeout-ms: 5000
  proxy-transfer-barrier:
    enabled: true
    timeout-ms: 5000
    channel: "LmCorePS"
```

Waterfall `plugins/LmCoreWaterfallBridge/config.yml`：

```yaml
listener:
  shared-secret: "same-secret-as-backend"

player-state-transfer-barrier:
  enabled: true
  timeout-ms: 5000
  channel: "LmCorePS"
```

# 必跑验证

在合并或部署前至少执行：

```powershell
mvn test
mvn package
mvn -f waterfall-bridge/pom.xml test
mvn -f waterfall-bridge/pom.xml package
powershell -NoProfile -ExecutionPolicy Bypass -File "scripts/Test-WaterfallBridgeSmoke.ps1"
powershell -NoProfile -ExecutionPolicy Bypass -File "scripts/Test-PlayerStateMySqlSchema.ps1" -Json
```

有 test-cell 环境时额外跑：

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File "scripts/Invoke-WaterfallBridgeSmoke.ps1" -SkipBuild -UseTestCellBc -Json -Scenario success -PlayerName Bot -TargetServer cell-03
powershell -NoProfile -ExecutionPolicy Bypass -File "scripts/Invoke-WaterfallBridgeSmoke.ps1" -SkipBuild -UseTestCellBc -Json -Scenario source-timeout -PlayerName Bot -TargetServer cell-03
```

# 灰度顺序

1. 只部署 LmCore V2 和 Waterfall bridge，不迁移业务插件状态，观察 `/lmcore status`。
2. 选择低风险插件接入一个 `PlayerStateHandle`，例如可重复恢复的等级、统计或任务进度。
3. 跑正常跨服、source timeout、断线保存和快速重复跨服。
4. 再接入第二个 handle，验证同一次转服的多 handle intent 分行。
5. 最后再考虑不可逆业务，例如经济扣款、抽奖发奖、稀有物品发放；这些业务必须有补偿或严格依赖 `save` 成功。

# 观察指标

- `/lmcore playerstate status <玩家|UUID>`：确认本地 handle 是 `READY`，`lease_epoch` 随 target consume 递增。
- `/lmcore playerstate transfers <玩家|UUID>`：确认正常转服最终为 `COMMITTED`，超时场景为 `FAILED` 或 `EXPIRED`。
- Waterfall 日志：成功场景应出现目标服 connect；阻断场景应出现 blocked transfer 且没有目标服 connect。
- 后端日志：不应持续刷 `WORKER_QUEUE_NEAR_FULL` 或 SQL timeout 相关异常。

# 回滚边界

- 如果只是桥接配置错误，优先修正 shared secret/channel 后 `/lmcore reload`，不要手动删数据库 session。
- 如果需要临时关闭转服屏障，必须先确认没有业务插件会在 target 读取旧 snapshot；否则关闭屏障等于回到 V1 风险模型。
- 回滚到 V1 前必须确认 `lmcore_player_state_transfer` 没有未完成 `REQUESTED` 或 `TRANSFER_READY` intent。
- 不要手动删除 `lmcore_player_state_session` 作为解锁手段；应先用 `/lmcore playerstate status` 和 transfers 诊断 owner、epoch 和 intent 状态。

# 停止灰度条件

- 出现保存成功但 target 读不到新值。
- 出现旧 source 在 target 接管后还能写入业务表。
- source timeout 后玩家仍进入目标服。
- `/lmcore status` 持续出现 `PROXY_BARRIER_*` 风险。
- MySQL schema 检查不是 `result=OK`。
