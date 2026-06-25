---
title: Current Focus
type: status
repo: LmCore-v2
last_verified: 2026-06-22
---

# 当前默认关注点

- `LmCore` 当前已经从“公共工具集合”扩展成“统一服务入口 + 轻量运维能力 + 跨服基础设施”。
- `waterfall-bridge` 继续负责 `serverId / serverGroup` 的稳定识别，并承载玩家状态转服屏障；任何改动都要先评估下游插件兼容性。
- `LmCore` 现已内建通用 `RedisEventService`，统一托管 Redis 连接、订阅、重连、主线程分发和 `/lmcore status` 可见性，但不承载任何业务 payload 语义。
- `PlayerDirectoryService` 的 bridge 在线列表查询必须守住 Bukkit 主线程边界：主线程只读缓存或本服 fallback，并把 bridge socket 查询放到异步刷新。
- `LmCore` 新增 runtime 规则计算边界：`ExpressionService` / `RuleService` 只做只读计算和判断，真实扣款、发奖、发物品必须由业务插件显式调用 `CostService` / `RewardService` 或底层 `ActionService`；玩家可见反馈类动作通过 `ExecutionService` 显式执行。
- 1.20.1 迁移先走“单 jar 双版本兼容”：1.20.1 服务端运行时使用 Java 17，`LmCore.jar` 继续以 Java 8 字节码作为最低兼容目标；分体产物只作为后手预案。详见 `knowledge/13-compatibility-1.20.1-plan.md`。
- `waterfall-bridge` 也纳入 1.20.1 / Lightfall 兼容线：当前 Lightfall jar 静态证据、1.12.2 后端代理 smoke 和 1.20.1 modern 后端 success/source-timeout smoke 均显示仍兼容同一个 bridge artifact；代理端通过 `/lmcorebridge status` 观察 proxy/runtime identity，部署必须显式指定代理插件目录 `"-Dbridge.deploy.dir=<proxy plugins dir>"`。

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
- AI HTTP 错误日志和异常只保留截断后的响应摘要，不能把第三方完整 error body 回显给命令或业务日志；同步 `chat(...)` 会拒绝 Bukkit 主线程调用，`chatAsync(...)` 使用 `LmCore-Ai-*` 有界线程池，AI 请求会限制消息数量、单条/总长度、temperature、max tokens 和最大响应字节数。
- `scripts/Invoke-TestCellLmCoreDiagnostics.ps1` 已把 `/lmcore runtime eval <玩家> {formula:100+20}` 纳入真实 test-cell 诊断 smoke；脚本会临时写入并恢复 `ops.json`，因此可稳定验证管理员诊断命令而不污染 cell 基线。
- `LmCore` 已内建 `logs/` 目录日志清理：
  - 只处理服务端根目录 `logs/` 的直接子文件
  - 匹配 `*.log`、`*.log.gz`
  - 排除 `latest.log` 和 `*.lck`
- `LmCore` 已内建通用 Redis 事件层：
  - 单频道、单信封，topic 支持精确匹配和 `*` glob 通配订阅，例如 `player.*`
  - Redis I/O 在线程中处理，业务回调统一切回 Bukkit 主线程
  - 可选启用应用层 HMAC 签名，生产优先使用 `redis.signing-secret-env` 或 `redis.signing-secret-file`；配置了弱密钥时 Redis runtime 会禁用
  - 入站事件会校验协议版本、eventId、topic、timestamp、payload/message 大小、重复 eventId 和同步分发积压；精确 topic 使用索引分发，通配订阅只扫描 wildcard bucket
  - 下游插件只应自定义自己的 `topic + payloadJson`
  - `/lmcore redis selftest [topic]` 可作为运维诊断入口，验证 RedisEventService 的真实订阅/发布往返；该命令不承载业务 payload 语义
- 现有 `config.yml` 在插件启动和 `/lmcore reload` 时会自动补齐缺失默认项，但不会覆盖用户已有值。
- 当前仓库的本地部署动作挂在 `mvn package`，不是 `mvn compile`。
- 当前 1.20.1 证据已覆盖 `cell-06` / Arclight 基础命令 smoke：`/lmcore status`、`/lmcore deps`、`/lmcore testdb`、runtime eval、`/lmcore reload` 均通过，`LmSquad` enabled，DB / Redis operational；2026-06-22 已补 PlaceholderAPI present 路径，`/lmcore runtime eval bot_player {papi:%lmcore_server_id%}` 返回 `value=cell-06`；同日已补 Redis pub/sub 真往返，`/lmcore redis selftest lmcore.selftest.diagnostics` 返回 `Redis selftest PASS` 和 `received=true`；Runtime selftest 已覆盖 `ExpressionService` / `RuleService` / `ActionService` / `CostService` / `RewardService` / `ExecutionService` 基础链路，输出 `Runtime selftest PASS`、`action.validate=true`、`cost.validate=true`、`reward.validate=true`、`execution.execute=true`、`unsupported-blocked=true` 和 `side-effects=message-only`，不会执行经济扣款或发奖；PlayerState V2 本体 selftest 已覆盖内部诊断 handle 的 `ensure=READY`、`save=SUCCESS`、`flush=true`、`release=true`、`persisted=true` 与 `cleanup=true`，不释放业务 handle；配置默认值迁移 smoke 已验证旧 `ai.user-agent` 不被覆盖且缺失的 `log-cleanup.*` 默认项会在启动和 `/lmcore reload` 后补回；ItemService smoke 已覆盖 Bukkit 原生物品 builder/emptySlot/playerHead、MythicMobs / NeigeItems 缺失时的只读 resolve 降级、MythicMobs 4.11.1 旧 API present、MythicMobs 5.1.4 API incompatible、NeigeItems 1.15.21 API incompatible、`NeigeItems-1.14.27 + ni-ExampleItem::{}*1` raw params fixture 成功解析，以及 `NeigeItems-Kotlin 1.21.151` latest 在 Arclight 下的 api-incompatible 负向 fixture；`/lmcore item give-selftest` 已覆盖真实发放、容量预检与背包差分清理诊断，Paper 1.20.1 + `NeigeItems-1.21.151 + ni-ExampleItem::{}*1` 真实发放 smoke 已 PASS，判据为 `given=1`、`dropped=0`、`cleanup=1`；Arclight 下 NI 1.21.x 仍因 NI 自身 NBT/scanner 初始化不支持混合端而只能作为负向 fixture，普通 `ni-ExampleItem*1` 仍不是 PASS 表达式；Economy smoke 已覆盖 PlayerCurrency `money` present、Vault + XConomy provider present，以及临时 `PlayerPoints-3.2.5.jar` fixture present；ChatService 已覆盖 PlayerChat 缺失时的 Bukkit fallback，以及临时 `PlayerChat-3.3.3.jar` fixture 下 `PlayerChannelChatEvent` / `PlayerChannelTellEvent` 反射事件路径；真实下游已覆盖 `LMMasterLoot` `/lmml count` handle 持久化和 GUI 单抽扣款/发奖/claimed/win_records 闭环。README 已更新为“1.12.2 legacy 基线 + 1.20.1 已验证运行矩阵”的支持口径，并保留 Paper/Arclight 的 NeigeItems 差异。
- 当前 Lightfall 证据已覆盖两层：一是 Lightfall 用 Java 17 启动并在 1.12.2 后端 `cell-02 -> cell-03` 完成代理兼容 smoke；二是 1.20.1 modern 后端 `cell-06 -> cell-07` 的 `success` 和 `source-timeout` 都已通过，覆盖 PlayerState transfer barrier 放行和阻断路径。modern bot 必须临时安装 `F:/minecraft/test-cells/artifacts/lightfallclient-1.2.0.jar`，该测试资产不进仓库。`Invoke-WaterfallBridgeSmoke.ps1` 的 modern wrapper 已向共享 BlackBoxPro 脚本下传 `-ConnectToBcTimeoutSec 10`，dry-run JSON 显示 `connectToBcTimeoutSecPending=false`、`connectToBcTimeoutSecStatus=supported`；共享脚本默认仍保持 legacy 45 秒。用户若还有另一个 BC 代理插件，只有它会影响 `ServerConnectEvent`、plugin message channel、转服命令、routing、权限/命令别名、代理加载顺序或共享配置时，才需要补 `Lightfall + LmCoreWaterfallBridge + 该代理插件` 共存 smoke；这不是当前 Lightfall 本体兼容结论的前置条件。后续增强项主要是更多生产下游/支付 provider GUI 闭环，以及用户具体 BC 端插件共存。
- 玩家状态跨服交接采用逻辑租约 + revision 校验 + handoff + Waterfall 转服前屏障，不使用长事务数据库锁。
- 玩家状态转服屏障默认使用 `lmcore:ps`，同时满足 1.13+ 命名空间格式和 Bukkit 1.12.2 的 20 字符限制；两端必须保持一致。
- Waterfall 转服屏障现在走 `prepare-transfer-intent`：源服只保存 dirty 状态并写入 `TRANSFER_READY` intent，不在代理放行前删除数据库 session。
- target 服加载时按 `pluginKey/stateKey/transferId + lease_epoch` fencing 消费 intent；同一次代理 transfer 下的多个 `PlayerStateHandle` 必须各自有独立 intent 行。
- 玩家状态转服请求复用 `server.proxy-bridge.shared-secret` / `listener.shared-secret` 做 HMAC 签名；后端 shared secret 为空时 Bukkit 屏障会禁用，避免客户端伪造 plugin message 触发 prepare。
- 玩家状态后台执行器现在支持多 worker：同一玩家仍按 `playerOperations` 串行，不同玩家可并行，避免单个慢 MySQL 操作拖住全服状态任务。
- 玩家状态框架会对通过它取得的 JDBC `Statement` / `PreparedStatement` 设置 `player-state.sql-query-timeout-seconds`，并把协调表显式建为 InnoDB，降低 MySQL 内部锁等待拖垮转服屏障的概率。
- `player-state.transfer-reaper-interval-seconds` 定期把过期 transfer intent 标为 `EXPIRED`，并刷新 `/lmcore status` 的 transfer 状态统计。
- `/lmcore playerstate status <玩家|UUID>`、`/lmcore playerstate transfers <玩家|UUID> [数量]`、`/lmcore playerstate reaper run` 和 `/lmcore playerstate selftest <玩家|UUID> [timeoutMillis]` 已作为 V2 诊断入口接入；查询和 selftest 都走异步调度，手动 reaper 只标记过期 intent，不删除 session。`playerstate selftest` 使用 LmCore 内部 `lmcore-selftest` handle 执行 ensure/save/flush/release、直查临时 marker 持久化并清理测试行，不调用 `releaseAll`。`/lmcore status` 会提示 SQL timeout 关闭、worker 队列接近满、最老 open transfer intent 等风险。

# 当前最需要注意

- 如果继续修改 `ServerIdentityService`、Redis 事件层、玩家状态同步或桥接协议，要先评估下游插件读取 `serverId / serverGroup / redis() / playerStates()` 的兼容面。
- 如果继续推进 1.20.1，先保持 Java 8 编译目标和单 jar 兼容，把版本差异压进 `CompatService` / adapter；只有触发 Java 17-only API、Paper 1.20.1-only 编译依赖或兼容层失控时，再评估 legacy / modern 分体。
- `scripts/Invoke-TestCellLmCoreDiagnostics.ps1` 已支持 1.20.1 的 `-CellConfigPath .../cells-1201.json` 和 `-UseDevStackConfig`；后者会用临时 MySQL client ini 访问 dev-stack `3307` 并在 cleanup 删除，同时写入 Redis `127.0.0.1:6380`、运行 Redis selftest、Runtime selftest、PlayerState selftest、配置默认值补齐、ChatService smoke、ItemService smoke 和 Economy smoke；可用 `-ExtraPluginJars`、`-ExtraPluginDataDirs`、`-ExpectVaultPresent`、`-ExpectPlayerPointsPresent`、`-RunPlayerChatPresentSmoke`、`-ExpectMythicMobsItemState`、`-ExpectNeigeItemsItemState` 补可选插件 present / incompatible / success 路径。NeigeItems 成功解析 fixture 使用 `-ExpectNeigeItemsItemState success -NeigeItemsProbeExpression 'ni-ExampleItem::{}*1' -NeigeItemsExpectedItemId ExampleItem`；Arclight latest 负向 fixture 使用 `F:/360下载/NeigeItems-1.21.151.jar -ExpectNeigeItemsItemState api-incompatible -NeigeItemsProbeExpression 'ni-ExampleItem::{}*1'`；Paper 1.20.1 + NI latest 发放专项使用 `scripts/Invoke-Paper1201NeigeItemsSmoke.ps1 -CellId cell-08 -SkipBuild -Json`，脚本会临时部署 Paper、PlaceholderAPI、`NeigeItems-1.21.151.jar` 并从 NI jar 解出默认数据，判据为 `Item give selftest PASS`、`given=1`、`dropped=0`、`cleanup=1`。LMMasterLoot 下游 handle smoke 追加 `-RunLMMasterLootSmoke`，并临时部署 `masterloot-1.1.0.jar` 与 `PlaceholderAPI-2.11.6.jar`；LMMasterLoot GUI 闭环用其仓库脚本 `scripts/Invoke-LMMasterLootGui1201Smoke.ps1 -CellId cell-08 -SkipBuild -Json`。PlayerChat present 专项需要加 `-SkipChatSmoke`，因为 fallback smoke 的判据刻意要求 PlayerChat missing。不要打印或写入 `.env` 密码。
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
- `success` 与 `source-timeout` 真实 test-cell 已在 legacy BC/Waterfall 路径和 Lightfall modern 后端路径跑通，判据以代理日志为准：成功必须出现目标服 `ServerConnector [target] has connected`；超时必须出现 `blocked transfer ... source server did not acknowledge`，且阻断后不能出现目标服连接。
- `scripts/Test-WaterfallBridgeSmoke.ps1` 是轻量脚本契约测试，当前只验证 `success` 和 `source-timeout` 的 dry-run JSON 输出。
