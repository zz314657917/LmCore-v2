---
title: Player State V2 Hardening Plan
type: design
repo: LmCore-v2
last_verified: 2026-04-27
---

# 结论

V2 主链路已经从 `release then connect` 升级为 `source prepare + transfer intent + target fencing consume`，下一阶段不要继续堆数据库锁或长事务。更稳妥的方向是上线硬化：让管理员能看见卡在哪里、能安全清理过期交接、能用脚本复现超时/乱序/崩溃场景，并给依赖 `LmCore` 的业务插件一个明确接入合同。

# 原则

- 数据安全优先：仍然 fail-closed，不能确认保存和接管时宁可取消转服。
- 不回退到 MySQL `GET_LOCK`、长事务行锁或后台延迟删除 session。
- 操作工具默认只读；任何修复动作必须是幂等、带条件更新、可记录原因。
- Redis 只做通知加速，不能成为唯一事实源。
- V2 后续改动继续只落在 `F:/mcplugins/LmCore-v2`。

# Phase 7: 运维诊断与恢复入口

目标：线上出问题时不用直接手改数据库，也不用靠猜日志。

状态：核心诊断入口已实现，2026-04-26。已接入 `/lmcore playerstate status <玩家|UUID>`、`/lmcore playerstate transfers <玩家|UUID> [数量]`、`/lmcore playerstate reaper run`；`/lmcore status` 的玩家状态区已输出 `SQL_TIMEOUT_DISABLED`、`WORKER_QUEUE_NEAR_FULL`、`OPEN_TRANSFER_OLDEST_MS` 风险提示，并新增“玩家状态转服屏障”章节输出 barrier 详细状态和 `PROXY_BARRIER_DISABLED`、`PROXY_BARRIER_SECRET_INVALID`、`PROXY_BARRIER_NOT_ACTIVE` 风险。

建议实现：

- `/lmcore playerstate status <player>`：按 player 输出每个 handle 的 `plugin_key`、`state_key`、session owner、`load_state`、`lease_epoch`、`transfer_id`、最近 touched 时间，以及本地 entry 状态。
- `/lmcore playerstate transfers <player>`：列出该玩家最近 N 条 transfer intent，包含 source、target、state、deadline、error_code。
- `/lmcore playerstate reaper run`：管理员手动触发一次过期 intent 标记，只允许把超过 deadline 的 open intent 标为 `EXPIRED`。
- `/lmcore status` 增加风险提示：open intent 最老年龄、worker queue 是否接近满、SQL timeout 是否关闭、proxy barrier 是否因 shared secret 为空被禁用。已接入。

验收：

- 单测覆盖 read-only 查询、手动 reaper 幂等、未知玩家输出。
- `mvn -Dtest=DefaultPlayerStateSyncServiceTest test` 通过。
- 手动命令不触碰未过期 intent，不删除 session。

# Phase 8: 转服故障注入与测试脚本

目标：把“源服慢、代理超时、目标抢跑、源服崩溃、第三服误接管”变成可重复脚本，而不是只靠人工撞。

状态：已接入首批场景，2026-04-26。`scripts/Invoke-WaterfallBridgeSmoke.ps1` 已接入 `-Scenario success|source-timeout|target-wrong-server|source-crash-after-ready|multi-handle` 和 `-Json` 汇总输出；`source-timeout` 当前通过 test-cell 临时 channel mismatch 模拟“源服不回 ack”，不向生产配置开放慢 store 或故障注入开关。真实 `success` 和 `source-timeout` 已跑通，wrapper 以 Waterfall 日志确认目标连接或 `blocked transfer ... source server did not acknowledge`，避免 BlackBoxPro target relay 在失败场景误判成功。`target-wrong-server`、`source-crash-after-ready`、`multi-handle` 已显式接入为 synthetic/unit-covered 场景：真实 BC 命令路径无法自然构造 wrong-target，无法安全暂停在 `TRANSFER_READY` 后再杀源服，test-cell runtime 也不注册多 handle；脚本会运行对应 `DefaultPlayerStateSyncServiceTest` 并输出 `observedState=unit-covered`。

建议实现：

- 扩展 `scripts/Invoke-WaterfallBridgeSmoke.ps1`，增加 `-Scenario`：
  - `success`：当前真实 BC 跨服成功链路。已接入。
  - `source-timeout`：source prepare 超过代理 timeout，代理取消转服，source 不应迟到删 session。已接入并通过真实 test-cell 验证。
  - `target-wrong-server`：intent 指向 A，B 服加载应 fail-closed。已接入为 synthetic/unit-covered，不误称真实 BC runtime 覆盖。
  - `source-crash-after-ready`：source 标 `TRANSFER_READY` 后停止，target 可按 intent 接管。已接入为 synthetic/unit-covered。
  - `multi-handle`：同一次代理 transfer 覆盖多个 state handle。已接入为 synthetic/unit-covered。
- 测试侧增加可控慢 store 或 hook，不在生产配置里开放危险注入。

验收：

- 每个 scenario 输出结构化 JSON：`ok`、`scenario`、`source`、`target`、`observedState`、`cleanup`。
- 失败场景必须证明玩家没有进入目标服或没有读旧快照。
- 测试结束清理 test-cell 进程、临时 helper、临时配置。
- `scripts/Test-WaterfallBridgeSmoke.ps1` 覆盖 `success` / `source-timeout` dry-run JSON 契约，以及 `target-wrong-server` dry-run 和单测支撑的 JSON 契约。

# Phase 9: MySQL schema 与迁移护栏

目标：真实库升级时先知道会改什么，避免在生产启动时才撞 DDL 问题。

状态：已接入基础护栏，2026-04-26。新增 `player-state.schema-auto-migrate: true` 默认配置，保持现有自动建表/补列/迁移主键行为；关闭后 `ensureCoordinatorTables` 只读校验三张协调表，缺表、缺列或主键不匹配会 fail-fast，不执行 DDL。新增 `/lmcore playerstate schema` 只读诊断，输出 `lmcore_player_state_session`、`lmcore_player_state_revision`、`lmcore_player_state_transfer` 的列和主键校验结果。新增 `scripts/Test-PlayerStateMySqlSchema.ps1`，会创建独立临时库并验证旧 `PRIMARY KEY (transfer_id)` 迁移为 `(plugin_key, state_key, transfer_id)`，默认自动删除测试库。

建议实现：

- 增加只读 schema inspect 工具或命令，输出 `lmcore_player_state_session`、`lmcore_player_state_revision`、`lmcore_player_state_transfer` 的列和主键是否符合 V2。已接入 `/lmcore playerstate schema`。
- 增加 `player-state.schema-auto-migrate: true` 配置；默认保持兼容自动迁移，但允许生产服先只读检查。已接入。
- 对 MySQL 旧表迁移补正式集成测试脚本，复用本机 `F:/services/MariaDB/client-root.ini` 时只创建独立测试库并自动清理。已接入 `scripts/Test-PlayerStateMySqlSchema.ps1`。
- 文档明确升级前备份和回滚边界：回滚到 V1 前必须确认没有未完成 `TRANSFER_READY` / `REQUESTED` intent。

验收：

- H2 单测继续覆盖默认自动迁移。
- MySQL 集成脚本能验证旧 `PRIMARY KEY (transfer_id)` 到复合主键迁移。已真实通过，输出 `primaryKey=PLUGIN_KEY,STATE_KEY,TRANSFER_ID` 与 `rowsWithSameTransferId=2`。
- auto-migrate 关闭时，缺列或主键不匹配应 fail-fast 并给出清晰错误。已由 H2 单测覆盖旧 session 表缺 `lease_epoch` 的路径。

# Phase 10: 下游插件接入合同

目标：让 `QQFarm`、`LMMasterLoot`、`LmSkillView` 等依赖方知道什么能做、什么不能做。

状态：已写入 `knowledge/09-player-state-integration-contract.md`，2026-04-26。合同按当前真实 API 描述 `ensureLoaded`、`snapshot`、`setSnapshot`、`save`、`flush/release`，并补充失败态、禁止模式、smoke 清单和运维检查入口。

建议写成 `knowledge/09-player-state-integration-contract.md`：

- 插件注册 state handle 后，读写必须经过 `ensureLoaded` / `snapshot` / `setSnapshot` / `save` 约定，不能绕过本地 snapshot 直接写共享表。
- Bukkit 主线程禁止阻塞式 flush/release；需要保存时走异步或由 LmCore 事件释放。
- `DATA_NOT_READY`、`STALE_SESSION`、`STALE_REVISION` 都是业务层必须尊重的失败态，不能当成功继续发奖励或扣货币。
- 多 handle 共享一次代理 transfer 是合法场景，下游插件不能假设一个玩家只有一个 state。
- 每个接入插件至少要有“跨服快速切换 + 重连 + 断线保存”的 smoke 清单。

验收：

- README 指向接入合同。
- 下游迁移任务能复制合同检查项，不需要重新解释 V2 语义。

# Phase 11: 发布与灰度

目标：V2 在测试服先可控上线，再决定是否替换 V1。

状态：已写入 `knowledge/10-player-state-v2-rollout-checklist.md`，2026-04-26。清单覆盖上线硬门槛、推荐配置、必跑验证、灰度顺序、观察指标、回滚边界和停止灰度条件。

建议步骤：

1. 在 V2 测试服启用 proxy barrier 与 shared secret，确认 `/lmcore status` 无红色风险。
2. 先选择一个低风险业务插件接入 V2 state handle，连续跑 `success` 与 `source-timeout` 场景。
3. 扩到多 handle 插件组合，重点测同玩家快速跨服和重复点击跨服命令。
4. 灰度期间保留 `player-state.proxy-transfer-barrier.enabled` 可关闭，但关闭前必须确认不会写旧快照。
5. 达到连续测试稳定后，再考虑把 V2 合并回主线或作为新仓库发布。

# Phase 12: 统一发布 smoke 入口

目标：把发布前必须复跑的 schema、BC 转服、诊断命令收口成一个可自动化入口。

状态：已接入，2026-04-27。新增 `scripts/Invoke-PlayerStateV2ReleaseSmoke.ps1`，顺序执行 MySQL schema smoke、Waterfall bridge smoke 契约测试、真实 BC `success`、真实 BC `source-timeout`、真实 LmCore diagnostics，并输出摘要 JSON。新增 `scripts/Test-PlayerStateV2ReleaseSmoke.ps1`，覆盖 wrapper 的 JSON 聚合、success/source-timeout 双场景调用、失败短路和 cleanup 聚合。

验收：

- `scripts/Test-PlayerStateV2ReleaseSmoke.ps1` 通过。
- `scripts/Invoke-PlayerStateV2ReleaseSmoke.ps1 -SkipBuild -Json` 通过，输出 `ok=true`。
- 成功 JSON 中 `bcSuccess.observedState=transfer-succeeded`，`bcSourceTimeout.observedState=transfer-cancelled`，diagnostics 两条命令均 `ok=true`。

# 推荐下一步

优先进入低风险业务插件试点。理由是核心一致性链路、诊断入口、schema 护栏、BC smoke 和统一发布 smoke 都已经通过；下一类风险在下游插件是否严格遵守 `knowledge/09-player-state-integration-contract.md` 的 READY 门闸、失败态和保存语义。
