---
title: Current Task
type: task
status: phase12-release-smoke-wrapper-passed
last_verified: 2026-04-27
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

Phase 1 `lease_epoch` fencing、Phase 2 `transfer intent` 表和内部 JDBC store、Phase 3 source prepare、Phase 4 target consume、Phase 5 bridge intent mode 都已实现并通过测试。Phase 6 的 transfer reaper、状态诊断、配置项和 smoke 脚本文案已编码完成，真实 BC smoke 和 MySQL 旧表 DDL 迁移验证均已通过。Phase 7 的 `/lmcore status` 已补“玩家状态转服屏障”章节，能显示 barrier 详细状态和 shared-secret / disabled / inactive 风险。Phase 8 已扩展 `scripts/Invoke-WaterfallBridgeSmoke.ps1` 的 scenario 与 JSON 输出，当前已覆盖 `success`、`source-timeout`、`target-wrong-server`、`source-crash-after-ready`、`multi-handle`。Phase 9 已接入基础 schema 护栏：`player-state.schema-auto-migrate` 默认开启，关闭后只读校验并 fail-fast，`/lmcore playerstate schema` 可输出三张协调表的列和主键状态；`scripts/Test-PlayerStateMySqlSchema.ps1` 可真实验证 MySQL 旧 transfer 表主键迁移并自动清理临时库。Phase 10 已补下游玩家状态 V2 接入合同 `knowledge/09-player-state-integration-contract.md`。Phase 11 已补发布与灰度清单 `knowledge/10-player-state-v2-rollout-checklist.md`。Phase 12 已新增统一发布 smoke 入口 `scripts/Invoke-PlayerStateV2ReleaseSmoke.ps1` 与回归测试 `scripts/Test-PlayerStateV2ReleaseSmoke.ps1`，可一条命令聚合 schema、BC success、BC source-timeout 与 diagnostics。Phase 1 实施计划保留在：

2026-04-27 已完成第一个业务插件试点：`F:/mcplugins/LmSkillView` 的技能升级等级已接入 `LmCore-v2` 的 `PlayerStateSyncService`，并通过本地 MySQL / test-cell smoke。该试点证明 V2 可以作为业务插件依赖替换 V1 进行灰度，但尚不代表可无条件全量替换 V1；全量替换前仍需逐个下游插件按接入合同跑 smoke，并确认 Waterfall bridge 与生产配置一致。

- `docs/superpowers/plans/2026-04-26-player-state-lease-epoch.md`

Phase 3 已把 Bukkit source 屏障从直接 `releaseAll` 切到 `prepareTransfer`。prepare 成功会保存 dirty snapshot、标记 session `TRANSFER_READY`、写入 `transfer_id`，并移除源服本地 entry；prepare 失败会标记 intent `FAILED` 并回滚已标记 session。

Phase 4 已让 target load 消费 `TRANSFER_READY`：只有 intent 目标服等于本服时，才会用 `session_id + transfer_id + lease_epoch` 原子接管 session、递增 `lease_epoch`、加载业务快照，并在同一事务内把 session 标为 `READY`、intent 标为 `COMMITTED`。错误目标服快速 fail-closed，过期 intent 标为 `EXPIRED` 且不接管。

Phase 5 已让 Waterfall 发出 `prepare-transfer-intent`，协议版本仍为 `2`。新请求包含独立 `transferId`、`fencingToken`、`deadlineAt`，并把这些字段纳入 HMAC；Bukkit 侧 source listener 读取后调用六参数 `prepareTransfer`，把 fencing token 存入 transfer intent。Bukkit 侧仍保留旧 `prepare-transfer` 解码兼容，旧请求会把 `requestId` 映射为 transfer/fencing 字段。

Phase 6 已补 transfer reaper：`player-state.transfer-reaper-interval-seconds` 控制定时标记过期 intent，并刷新 `/lmcore status` 的 `Transfer intents` 统计。自审发现并修复一个 V2 结构风险：同一次代理 transfer 会被多个 `PlayerStateHandle` 复用，transfer intent 表必须按 `(plugin_key, state_key, transfer_id)` 分行，否则第一个 handle commit 后后续 handle 会失败；旧 `transfer_id` 单列主键表已有迁移测试覆盖。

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
- `mvn "-Dtest=DefaultPlayerStateSyncServiceTest#targetConsumesPreparedTransferIntentAndCommitsIt" test`：先失败后通过，覆盖 Phase 4 红绿测试。
- `mvn "-Dtest=DefaultPlayerStateSyncServiceTest#targetConsumesPreparedTransferIntentAndCommitsIt+wrongTargetCannotConsumePreparedTransferIntent+targetDoesNotConsumeExpiredPreparedTransferIntent" test`：通过，3 tests。
- `mvn "-Dtest=DefaultPlayerStateSyncServiceTest" test`：通过，34 tests。
- `mvn "-Dtest=PlayerStateTransferIntentStoreTest" test`：通过，4 tests。
- `mvn test`：通过，54 tests。
- `mvn -f waterfall-bridge/pom.xml test`：通过，9 tests。
- `mvn "-Dtest=PlayerStateTransferMessagesTest#prepareTransferIntentRequestDecodesTransferFieldsAndDeadline+prepareTransferIntentRejectsTokenThatDoesNotSignDeadline" test`：先失败后通过，覆盖 Bukkit intent 协议红绿测试。
- `mvn "-Dtest=DefaultPlayerStateSyncServiceTest#prepareTransferStoresProxyFencingToken" test`：先失败后通过，覆盖 source prepare 存储代理 fencing token。
- `mvn -f waterfall-bridge/pom.xml "-Dtest=PlayerStateTransferBarrierTest#transferRequestUsesIntentModePayload" test`：先失败后通过，覆盖 Waterfall 发包切到 intent mode。
- `mvn "-Dtest=DefaultPlayerStateSyncServiceTest#targetConsumesPreparedTransferForMultipleStateHandles" test`：先失败后通过，覆盖多 `PlayerStateHandle` 共用代理 transferId 时逐状态消费 intent。
- `mvn "-Dtest=DefaultPlayerStateSyncServiceTest#transferReaperExpiresOpenIntentsAndUpdatesStatus" test`：先缺方法失败后通过，覆盖 reaper 过期标记和 status 统计。
- `mvn "-Dtest=PlayerStateTransferIntentStoreTest#oldTransferIntentTableIsMigratedForScopedRows" test`：先旧表缺 scoped 列失败后通过，覆盖旧 transfer 表迁移。
- `mvn "-Dtest=PlayerStateTransferIntentStoreTest" test`：通过，5 tests。
- `mvn "-Dtest=DefaultPlayerStateSyncServiceTest" test`：通过，37 tests。
- `mvn test`：通过，60 tests。
- `mvn -f waterfall-bridge/pom.xml test`：通过，10 tests。
- `powershell -ExecutionPolicy Bypass -File "scripts/Invoke-WaterfallBridgeSmoke.ps1" -SkipBuild -PlayerName Bot -TargetServer cell-03`：通过，脚本输出 prepare intent 期望文案和 bot/控制台命令。
- `mvn package`：通过，60 tests，并按现有 Maven 配置复制 `LmCore.jar` 到本地 Paper 插件目录。
- `mvn -f waterfall-bridge/pom.xml package`：通过，10 tests，并按现有 Maven 配置复制 Waterfall bridge jar 到本地 Paper 插件目录。
- `powershell -ExecutionPolicy Bypass -File "scripts/Invoke-WaterfallBridgeSmoke.ps1" -UseTestCellBc -PlayerName Bot -TargetServer cell-03`：通过，真实 BC test-cell 完成 `cell-02 -> cell-03` 跨服，并完成 stop/restore/release 清理。
- 临时 Java/JDBC 验证器直连 `127.0.0.1:3306` MySQL：通过，旧 `PRIMARY KEY (transfer_id)` 的 `lmcore_player_state_transfer` 可迁移为 `PRIMARY KEY (plugin_key, state_key, transfer_id)`；同一 `transfer_id` 不同 `state_key` 可共存，完全重复复合键被 MySQL 拒绝。
- `mvn "-Dtest=DefaultPlayerStateSyncServiceTest#playerStatusLinesIncludeLocalAndDatabaseSession+playerTransferLinesListRecentTransferIntents+transferReaperExpiresOpenIntentsAndUpdatesStatus" test`：先缺公开诊断方法失败后通过，覆盖 Phase 7 服务层诊断和手动 reaper。
- `mvn "-Dtest=DefaultPlayerStateSyncServiceTest#statusLinesWarnWhenSqlTimeoutDisabledAndOpenTransferIsOld" test`：先缺风险提示失败后通过，覆盖 SQL timeout 关闭和 open transfer 最老年龄提示。
- `mvn "-Dtest=LmCoreCommandTest" test`：先命令路由未接入失败后通过，覆盖 `/lmcore playerstate status` 和 `/lmcore playerstate reaper run`。
- `mvn test`：通过，65 tests。
- `git diff --check`：通过，无空白错误，仅 Windows CRLF 提示。
- `mvn package`：通过，65 tests，并按现有 Maven 配置复制 `LmCore.jar` 到本地 Paper 插件目录。
- `powershell -NoProfile -ExecutionPolicy Bypass -File "scripts/Test-WaterfallBridgeSmoke.ps1"`：先因主脚本缺少 `-Json` 红测失败，补脚本后通过，覆盖 `success` / `source-timeout` dry-run JSON 契约。
- `powershell -NoProfile -ExecutionPolicy Bypass -File "scripts/Invoke-WaterfallBridgeSmoke.ps1" -SkipBuild -Scenario success -PlayerName Bot -TargetServer cell-03`：通过，输出现有人工跨服命令清单。
- `powershell -NoProfile -ExecutionPolicy Bypass -File "scripts/Invoke-WaterfallBridgeSmoke.ps1" -SkipBuild -UseTestCellBc -Json -Scenario success -PlayerName Bot -TargetServer cell-03`：通过，输出 `ok=true`、`observedState=transfer-succeeded`、`cleanup.deploymentRestored=true`，并通过 Waterfall 日志确认 `targetObservation.targetConnected=true`。
- `powershell -NoProfile -ExecutionPolicy Bypass -File "scripts/Invoke-WaterfallBridgeSmoke.ps1" -SkipBuild -DryRun -Json -Scenario source-timeout -PlayerName Bot -TargetServer cell-03`：通过，输出 `expectedOutcome=transfer-cancelled` 与 `observedState=dry-run`。
- `powershell -NoProfile -ExecutionPolicy Bypass -File "scripts/Invoke-WaterfallBridgeSmoke.ps1" -SkipBuild -UseTestCellBc -DryRun -Json -Scenario source-timeout -PlayerName Bot -TargetServer cell-03`：通过，输出 test-cell dry-run、临时 channel mismatch 故障注入说明与 `deploymentRestored=true`。
- `powershell -NoProfile -ExecutionPolicy Bypass -File "scripts/Invoke-WaterfallBridgeSmoke.ps1" -SkipBuild -UseTestCellBc -Json -Scenario source-timeout -PlayerName Bot -TargetServer cell-03`：第一次因 test-cell 租约占用返回 `ok=false`；修正脚本配置注入和 BC 日志判据后已通过，输出 `ok=true`、`observedState=transfer-cancelled`、`cleanup.deploymentRestored=true`。关键证据：source 后端启动为 `channel=LmCoreNoAck`，Waterfall 日志包含 `blocked transfer ... source server did not acknowledge`，且阻断后没有 `ServerConnector [cell-03] has connected`。
- `powershell -NoProfile -ExecutionPolicy Bypass -File "scripts/Test-WaterfallBridgeSmoke.ps1"`：再次通过，新增覆盖 `target-wrong-server` dry-run JSON 契约和非 dry-run unit-backed JSON 契约。
- `powershell -NoProfile -ExecutionPolicy Bypass -File "scripts/Invoke-WaterfallBridgeSmoke.ps1" -Scenario target-wrong-server -Json -PlayerName Bot -TargetServer cell-03`：通过，输出纯 JSON，`ok=true`、`expectedOutcome=target-load-failed`、`observedState=unit-covered`，并运行 `DefaultPlayerStateSyncServiceTest#wrongTargetCannotConsumePreparedTransferIntent`。该场景显式标记 `synthetic=true`，因为真实 BC 命令路径不会自然生成 intent target 与 connect target 不一致的流量。
- `powershell -NoProfile -ExecutionPolicy Bypass -File "scripts/Test-WaterfallBridgeSmoke.ps1"`：再次通过，新增覆盖 `source-crash-after-ready` 与 `multi-handle` 的 dry-run JSON 契约和非 dry-run unit-backed JSON 契约；三个 unit-backed 场景都会在非 dry-run 下运行对应 `DefaultPlayerStateSyncServiceTest`。
- `mvn "-Dtest=DefaultPlayerStateSyncServiceTest#schemaAutoMigrateDisabledFailsFastOnOldCoordinatorTable+schemaLinesReportCoordinatorSchemaWithoutMutating" test`：通过，覆盖关闭自动迁移后的旧 session 表 fail-fast 和只读 schema 输出不补列。
- `mvn "-Dtest=LmCoreCommandTest#playerStateSchemaCommandPrintsSchemaDiagnostics" test`：通过，覆盖 `/lmcore playerstate schema` 命令路由。
- `powershell -NoProfile -ExecutionPolicy Bypass -File "scripts/Test-PlayerStateMySqlSchema.ps1" -Json`：通过，临时库自动删除；输出 `migratedPrimaryKey=true`、`duplicateTransferIdAcrossStates=true`、`primaryKey=PLUGIN_KEY,STATE_KEY,TRANSFER_ID`、`rowsWithSameTransferId=2`。
- `mvn "-Dtest=LmCoreCommandTest" test`：通过，新增覆盖 `/lmcore status` 输出玩家状态转服屏障风险，以及 `playerstate schema` tab completion。
- `knowledge/09-player-state-integration-contract.md`：已补接入合同，覆盖真实 API、失败态、禁止模式、smoke 清单和运维检查。
- `knowledge/10-player-state-v2-rollout-checklist.md`：已补发布与灰度清单，覆盖上线硬门槛、必跑验证、灰度顺序、观察指标、回滚边界和停止条件。
- `mvn package`：通过，70 tests，并按现有 Maven 配置复制 `LmCore.jar` 到本地 Paper 插件目录。
- `mvn -f waterfall-bridge/pom.xml package`：通过，10 tests，并按现有 Maven 配置复制 Waterfall bridge jar 到本地 Paper 插件目录。
- `powershell -NoProfile -ExecutionPolicy Bypass -File "scripts/Test-WaterfallBridgeSmoke.ps1"`：通过，smoke 脚本契约测试成功。
- `powershell -NoProfile -ExecutionPolicy Bypass -File "scripts/Test-PlayerStateMySqlSchema.ps1" -Json`：通过，临时库自动删除；输出 `migratedPrimaryKey=true`、`duplicateTransferIdAcrossStates=true`、`primaryKey=PLUGIN_KEY,STATE_KEY,TRANSFER_ID`。
- `powershell -NoProfile -ExecutionPolicy Bypass -File "scripts/Invoke-WaterfallBridgeSmoke.ps1" -UseTestCellBc -Json -Scenario success -PlayerName Bot -TargetServer cell-03`：先发现 `-Json` 构建阶段会把 Maven stderr warning 误当失败；修复脚本后通过，输出 `ok=true`、`observedState=transfer-succeeded`、`cleanup.deploymentRestored=true`，Waterfall 日志确认 `targetConnected=true`。
- `powershell -NoProfile -ExecutionPolicy Bypass -File "scripts/Invoke-WaterfallBridgeSmoke.ps1" -SkipBuild -UseTestCellBc -Json -Scenario source-timeout -PlayerName Bot -TargetServer cell-03`：通过，输出 `ok=true`、`observedState=transfer-cancelled`、`cleanup.deploymentRestored=true`，Waterfall 日志确认 `blocked=true` 且 `targetConnectedAfterBlock=false`。
- `powershell -NoProfile -ExecutionPolicy Bypass -File "scripts/Test-WaterfallBridgeSmoke.ps1"`：修复后再次通过，新增 fake Maven 回归覆盖：JSON 模式下 Maven stderr 有 warning 但 exit code 为 0 时不应失败。
- `powershell -NoProfile -ExecutionPolicy Bypass -File "scripts/Invoke-TestCellLmCoreDiagnostics.ps1" -SkipBuild -Json -CellId cell-02`：通过，真实 test-cell 启动 LmCore 后执行 `/lmcore status` 与 `/lmcore playerstate schema`；脚本会准备临时 MySQL schema、验证 transfer 旧主键迁移、补齐 session/revision 协调表、检查无 `PROXY_BARRIER_*` / `SQL_TIMEOUT_DISABLED` / `WORKER_QUEUE_NEAR_FULL` / `OPEN_TRANSFER_OLDEST_MS` 风险，并在结束后 stop、restore、release、删除临时库。
- `powershell -NoProfile -ExecutionPolicy Bypass -File "scripts/Test-PlayerStateV2ReleaseSmoke.ps1"`：通过，覆盖统一发布 smoke wrapper 的 JSON 聚合、BC success/source-timeout 双场景调用和失败短路。
- `powershell -NoProfile -ExecutionPolicy Bypass -File "scripts/Invoke-PlayerStateV2ReleaseSmoke.ps1" -SkipBuild -Json`：通过，统一入口顺序执行 schema smoke、Waterfall bridge smoke 契约测试、真实 BC `success`、真实 BC `source-timeout`、真实 LmCore diagnostics；输出 `ok=true`，`bcSuccess.observedState=transfer-succeeded`，`bcSourceTimeout.observedState=transfer-cancelled`，`diagnostics.commands` 两条命令均 `ok=true`，总 cleanup 显示 `deploymentRestored=true`、`databaseDropped=true`、`diagnosticDatabaseDropped=true`、`leaseReleased=true`。
- `F:/mcplugins/LmSkillView` 业务试点：`mvn test` 通过；`blackboxpro-manual-session` 以 `F:/mcplugins/LmCore-v2/target/lm-core-1.1.0-SNAPSHOT.jar` 部署为 `LmCore.jar` 后，`open` 返回 `ok=true`、`relayOk=true`、`botReady=true`、`profileHealthOk=true`，`close` 返回 `ok=true` 并恢复 test-cell 基线 `LmCore.jar=1510548`。

# 下一步

已提交基线：`68d5691 实现玩家状态 V2 transfer intent 接管链路`。

Phase 7 已实现核心诊断入口：`/lmcore playerstate status <玩家|UUID>`、`/lmcore playerstate transfers <玩家|UUID> [数量]`、`/lmcore playerstate reaper run`。Phase 8 已开始：`Invoke-WaterfallBridgeSmoke.ps1` 支持 `-Scenario success|source-timeout|target-wrong-server|source-crash-after-ready|multi-handle` 与 `-Json` 输出；`source-timeout` 用 test-cell 临时 channel mismatch 模拟源服无 ack，避免在生产配置中加入危险故障注入。真实 `success` 与 `source-timeout` 均已跑通，wrapper 以 Waterfall 日志确认目标连接或阻断，避免 BlackBoxPro relay 在失败场景误判成功；其余三个因真实 BC 路径无法安全自然构造，已作为 synthetic/unit-covered 场景接入。

后续硬化计划见：

- `knowledge/08-player-state-v2-hardening-plan.md`

下一步建议继续选择低风险业务插件按 `knowledge/09-player-state-integration-contract.md` 做 V2 接入试点；发布前统一验证入口已收口为 `scripts/Invoke-PlayerStateV2ReleaseSmoke.ps1 -SkipBuild -Json`。继续保持 V2 改动只落在 `F:/mcplugins/LmCore-v2`。当前可替代 V1 的范围是“已按合同完成 smoke 的试点插件”，不是全量下游插件。
