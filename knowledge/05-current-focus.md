---
title: Current Focus
type: status
repo: LmCore-v2
last_verified: 2026-04-30
---

# 当前默认关注点

- `LmCore` 当前已经从“公共工具集合”扩展成“统一服务入口 + 轻量运维能力 + 跨服基础设施”。
- `waterfall-bridge` 继续负责 `serverId / serverGroup` 的稳定识别，并承载玩家状态转服屏障；任何改动都要先评估下游插件兼容性。
- `LmCore` 现已内建通用 `RedisEventService`，统一托管 Redis 连接、订阅、重连、主线程分发和 `/lmcore status` 可见性，但不承载任何业务 payload 语义。
- `PlayerDirectoryService` 的 bridge 在线列表查询必须守住 Bukkit 主线程边界：主线程只读缓存或本服 fallback，并把 bridge socket 查询放到异步刷新。
- `LmCore` 新增 runtime 规则计算边界：`ExpressionService` / `RuleService` 只做只读计算和判断，真实扣款、发奖、发物品必须由业务插件显式调用 `CostService` / `RewardService` 或底层 `ActionService`；玩家可见反馈类动作通过 `ExecutionService` 显式执行。

# 本轮稳定结论

- 多服身份信息统一由 `ServerIdentityService` 提供：
  - `serverId` 表示具体子服
  - `serverGroup` 表示业务分组
  - `serverDisplayName` 只做人类可读展示
- Bukkit 侧已经同时暴露 `LmCoreApi` 与 PlaceholderAPI 入口，适合强依赖和弱依赖两类下游插件。
- runtime 表达式不能产生副作用；GUI、PAPI、预览文本、条件说明都只能调用 `ExpressionService.render/evaluate` 或 `RuleService.evaluate`。
- `ActionService.validate` 不产生副作用；`ActionService.execute` 才允许通过 `EconomyService` 和 `ItemService` 执行经济/物品动作，执行阶段会按最终解析出的经济金额再次校验正数和余额，失败时会对已完成的经济扣款做 best-effort 退款。`CostService` / `RewardService` 已作为第二阶段首选 API 接入，当前是 action-backed 薄封装。
- `ExecutionService` 已作为第三阶段安全执行模块接入：v1 支持 `message`、`broadcast/messageAll`、`actionBar/actionBarAll`、`title/titleAll`、`sound`、`closeInventory` 和计划式 `[delay]`；`delay` 只通过 Bukkit scheduler 延后后续步骤，不阻塞线程，不执行命令。`[console]`、`[command]`、`[op]`、`[chat]`、`[kick]`、`[stp]` 仍会被解析为 unsupported 并在 validate 阶段明确失败。
- 首批可调用 `ExecutionService` 的下游为 `Lmshop`、`LMMasterLoot`、`LmVIP`、`LmBattlePass` 和 `LmQuestTracker`。当前 `LmVIP`、`LmBattlePass`、`LMMasterLoot` 已补 test-cell 运行态反馈证据；`Lmshop` 命令购买反馈已通过但真实 Germ 点击仍 `BLOCKED`；`LmQuestTracker` 只读路径无副作用已验证，真实 Chemdah 完成反馈缺 fixture 仍 `BLOCKED`。
- `/lmcore reload` 不应在数据库 profile 配置未变化且旧状态可用时重建 Hikari 连接池；`DefaultDatabaseService` 现在按 `ProfileSettings` 等价比较复用旧 `ProfileState`。
- PlayerState coordinator schema 初始化按数据库去重，不再按每个 `StateHandle` 重复执行；snapshot 仍是引用语义，业务插件应传不可变对象或防御性副本。
- AI HTTP 错误日志和异常只保留截断后的响应摘要，不能把第三方完整 error body 回显给命令或业务日志。
- `scripts/Invoke-TestCellLmCoreDiagnostics.ps1` 已把 `/lmcore runtime eval <玩家> {formula:100+20}` 纳入真实 test-cell 诊断 smoke；脚本会临时写入并恢复 `ops.json`，因此可稳定验证管理员诊断命令而不污染 cell 基线。
- `LmCore` 已内建 `logs/` 目录日志清理：
  - 只处理服务端根目录 `logs/` 的直接子文件
  - 匹配 `*.log`、`*.log.gz`
  - 排除 `latest.log` 和 `*.lck`
- `LmCore` 已内建通用 Redis 事件层：
  - 单频道、单信封，topic 支持精确匹配和 `*` glob 通配订阅，例如 `player.*`
  - Redis I/O 在线程中处理，业务回调统一切回 Bukkit 主线程
  - 下游插件只应自定义自己的 `topic + payloadJson`
- 现有 `config.yml` 在插件启动和 `/lmcore reload` 时会自动补齐缺失默认项，但不会覆盖用户已有值。
- 当前仓库的本地部署动作挂在 `mvn package`，不是 `mvn compile`。
- 玩家状态跨服交接采用逻辑租约 + revision 校验 + handoff + Waterfall 转服前屏障，不使用长事务数据库锁。
- Bukkit 1.12.2 plugin message channel 限制 20 字符，玩家状态转服屏障默认使用 `LmCorePS`，两端必须保持一致。
- Waterfall 转服屏障现在走 `prepare-transfer-intent`：源服只保存 dirty 状态并写入 `TRANSFER_READY` intent，不在代理放行前删除数据库 session。
- target 服加载时按 `pluginKey/stateKey/transferId + lease_epoch` fencing 消费 intent；同一次代理 transfer 下的多个 `PlayerStateHandle` 必须各自有独立 intent 行。
- 玩家状态转服请求复用 `server.proxy-bridge.shared-secret` / `listener.shared-secret` 做 HMAC 签名；后端 shared secret 为空时 Bukkit 屏障会禁用，避免客户端伪造 plugin message 触发 prepare。
- 玩家状态后台执行器现在支持多 worker：同一玩家仍按 `playerOperations` 串行，不同玩家可并行，避免单个慢 MySQL 操作拖住全服状态任务。
- 玩家状态框架会对通过它取得的 JDBC `Statement` / `PreparedStatement` 设置 `player-state.sql-query-timeout-seconds`，并把协调表显式建为 InnoDB，降低 MySQL 内部锁等待拖垮转服屏障的概率。
- `player-state.transfer-reaper-interval-seconds` 定期把过期 transfer intent 标为 `EXPIRED`，并刷新 `/lmcore status` 的 transfer 状态统计。
- `/lmcore playerstate status <玩家|UUID>`、`/lmcore playerstate transfers <玩家|UUID> [数量]` 和 `/lmcore playerstate reaper run` 已作为 V2 Phase 7 诊断入口接入；查询走异步调度，手动 reaper 只标记过期 intent，不删除 session。`/lmcore status` 会提示 SQL timeout 关闭、worker 队列接近满、最老 open transfer intent 等风险。

# 当前最需要注意

- 如果继续修改 `ServerIdentityService`、Redis 事件层、玩家状态同步或桥接协议，要先评估下游插件读取 `serverId / serverGroup / redis() / playerStates()` 的兼容面。
- 如果继续扩展 runtime，不要把 `setBlock`、`dropItem`、任意 JavaScript 或控制台命令放进表达式；需要这类能力时应新增显式 action/reward type、默认关闭并单独验证。安全执行模块细节见 `knowledge/12-runtime-execution-module.md`。
- 如果继续改日志清理、Redis 配置或状态输出，默认要同步：
  - `src/main/resources/config.yml`
  - `/lmcore status` 输出
  - `knowledge/03-build-and-verify.md`

# 2026-04-25 补充
- Waterfall bridge 新增 `/lmcorebridge`（别名 `/lmcb`）作为 bot/手测跨服辅助命令；`send` 仍走 `ServerConnectEvent.Reason.COMMAND`，会触发现有玩家状态转服屏障。
- BC/Waterfall 跨服 smoke 入口固定为 `scripts/Invoke-WaterfallBridgeSmoke.ps1`；默认跑 bridge 测试，传入 `-PlayerName` 与 `-TargetServer` 后输出可给代理控制台或 bot 执行的跨服命令。
- `scripts/Invoke-WaterfallBridgeSmoke.ps1 -UseTestCellBc` 会临时部署 `LmCore.jar` 到后端 test-cell、部署 Waterfall bridge 到 BC，并调用 BlackBoxPro 的 `Run-TestCellBcSmoke.ps1 -CrossServerCommandTemplate "lmcorebridge send {target}"` 做真实 bot 跨服链路。
- 该 BC smoke 已在 2026-04-25 用 `cell-02 -> cell-03` 跑通：bot 执行 `lmcorebridge send cell-03` 后目标后端 relay 成功，脚本完成 stop / restore / release / 临时 jar 清理。
- 收尾验证不能停在 `compile`，至少要确认 `mvn test`、`mvn package` 和本地插件目录产物。

# 2026-04-26 Phase 8 补充
- `scripts/Invoke-WaterfallBridgeSmoke.ps1` 已支持 `-Scenario success|source-timeout` 与 `-Json` 结构化输出；`source-timeout` 使用 test-cell 临时 channel mismatch 模拟源服不回 ack，不把故障注入暴露为生产配置。
- `success` 与 `source-timeout` 真实 test-cell 已跑通，判据以 Waterfall 日志为准：成功必须出现目标服 `ServerConnector [target] has connected`；超时必须出现 `blocked transfer ... source server did not acknowledge`，且阻断后不能出现目标服连接。
- `scripts/Test-WaterfallBridgeSmoke.ps1` 是轻量脚本契约测试，当前只验证 `success` 和 `source-timeout` 的 dry-run JSON 输出。
