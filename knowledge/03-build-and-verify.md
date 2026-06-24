---
title: Build And Verify
type: build
repo: LmCore-v2
last_verified: 2026-06-22
---

# 构建工具
- Maven

# 常用构建命令
- `mvn compile`
- `mvn package`
- `mvn test`

# 产物目录
- `target/`
- `waterfall-bridge/target/`

# 当前仓库的关键构建事实
- `mvn compile` 只验证主工程编译，不会执行本地测试服部署复制
- 主工程 `pom.xml` 已通过 `maven-antrun-plugin` 在 `package` 阶段复制产物到：
  - `F:/minecraft/server/paper-1.12.2/plugins/LmCore.jar`
- 主工程 `pom.xml` 现在也统一 shade Redis 依赖，业务插件不需要再各自打包 Jedis
- `waterfall-bridge/pom.xml` 默认 `package` 只构建代理插件，不再复制到 Bukkit `plugins/` 目录
- 需要本地部署 Waterfall/Lightfall bridge 时，显式传入代理插件目录：
  - `mvn -f waterfall-bridge/pom.xml package -DskipTests "-Dbridge.deploy.dir=<proxy plugins dir>"`
- 当前仓库已经有 `src/test/java/`，不再是“只有编译验证”的状态

# 验证建议
- 代码改动后先跑最小相关命令，但不要把 `compile` 当作部署完成
- 涉及命令、配置、桥接、PlaceholderAPI、日志清理或本地部署时，至少跑一次 `mvn package`
- 涉及 player-state 多服协调时，先跑 `mvn -Dtest=DefaultPlayerStateSyncServiceTest,PlayerStateTransferMessagesTest test`
- 涉及 Waterfall/Lightfall 转服屏障时，先跑 `mvn -f waterfall-bridge/pom.xml test`
- 需要验证 bridge 产物复制时，只复制到代理插件目录，使用带引号的 `"-Dbridge.deploy.dir=..."`，不要把 bridge jar 放进 Bukkit/Paper 插件目录
- 涉及纯工具类或格式化逻辑时，可优先跑 `mvn test`
- 涉及用户可见行为时，补一份手动验证步骤到知识库或任务记录

# 当前建议的验证顺序
1. 纯 Java 逻辑或 formatter 变更：`mvn test`
2. 插件主工程代码或资源变更：`mvn compile`
3. 需要确认本地部署、配置补齐、命令或桥接收尾时：`mvn package`
4. `package` 后检查目标插件文件是否已更新：
   - `F:/minecraft/server/paper-1.12.2/plugins/LmCore.jar`
5. 1.20.1 / Arclight 运行态 smoke：先跑 dev-stack 预检，再用 `cells-1201.json` 的 test-cell；涉及 LmCore DB/Redis/config defaults/Runtime/PlayerState/ChatService/ItemService/EconomyService 的 diagnostics 使用 `scripts/Invoke-TestCellLmCoreDiagnostics.ps1 -CellConfigPath F:/mcplugins/BlackBoxPro-dev-2.0/scripts/test-cells/cells-1201.json -UseDevStackConfig`；`-UseDevStackConfig` 会启用 Redis selftest、写入 dev-stack Redis `127.0.0.1:6380`，并运行 Runtime selftest、PlayerState selftest、配置默认值补齐、ChatService smoke、ItemService smoke 与 economy smoke，结束后必须 stop + release，并确认对应端口无监听、lease 为 `locked=false`。需要验证可选插件 present 路径时，用 `-ExtraPluginJars` 临时部署 fixture，并按场景加 `-ExpectVaultPresent`、`-ExpectPlayerPointsPresent`、`-RunPlayerChatPresentSmoke`、`-ExpectMythicMobsItemState` 或 `-ExpectNeigeItemsItemState`
6. Lightfall + 1.20.1 modern 转服 smoke：使用 `scripts/Invoke-WaterfallBridgeSmoke.ps1 -BackendProfile modern-1201 -UseTestCellBc -UseDevStackConfig`；bot 必须通过 `-ModernBotExtraModJars F:/minecraft/test-cells/artifacts/lightfallclient-1.2.0.jar` 临时安装 Lightfall client mod，否则 Lightfall 会拒绝 Forge handshake。当前 wrapper 会给共享 BlackBoxPro `Run-TestCellBcSmoke.ps1` 下传 `-ConnectToBcTimeoutSec 10`；共享脚本默认值仍为 legacy 45 秒，modern dry-run JSON 显示 `connectToBcTimeoutSec=10`、`connectToBcTimeoutSecPending=false` 和 `connectToBcTimeoutSecStatus=supported`；`scripts/Test-WaterfallBridgeSmoke.ps1` 已额外覆盖 modern `source-timeout` dry-run 的 no-ack 故障注入、`proxyTimeoutMs=1000`、10 秒连接超时和 `PlaceholderAPI*.jar` 依赖预览
7. PlayerState V2 发布级 release smoke：先确认 dev-stack healthy，再创建仅本次使用的临时 MySQL client ini 指向 dev-stack root 账号 `127.0.0.1:3307`，然后执行 `powershell -NoProfile -ExecutionPolicy Bypass -File "scripts/Invoke-PlayerStateV2ReleaseSmoke.ps1" -SkipBuild -Json -MySqlClientConfigPath <temp-dev-stack-ini>`。不要使用默认 `F:/services/MariaDB/client-root.ini`，除非确认本机 MariaDB `127.0.0.1:3306` 正在运行。通过判据为 JSON `ok=true`，`schema`、`bridgeContract`、`bcSuccess`、`bcSourceTimeout`、`diagnostics` 均通过，`bcSuccess.observedState=transfer-succeeded`，`bcSourceTimeout.observedState=transfer-cancelled`，cleanup 中 `deploymentRestored/databaseDropped/diagnosticDatabaseDropped/leaseReleased` 均为 `true`；完成后删除临时 ini，并复查 `cell-01..05` lease、`25570/25575/25585/25595/25605/25645/38080..38121` 端口、test-cell `java/javaw/cmd` 进程、BC helper/launcher 均无残留

# 手动验证重点
- `/lmcore status`：确认 `serverId / serverGroup / serverDisplayName`、AI 配置、日志清理状态，以及 Redis `enabled / operational / channel / last-error` 是否符合预期
- 1.20.1 / Arclight smoke 时，`/lmcore status` 的“运行兼容”分区必须显示 Java runtime 为 17 系列、`Plugin bytecode target: Java 8`、`Compatibility strategy: single-jar dual-version`
- `/lmcore deps`：确认 `Runtime compatibility` 与 `Compat` 输出能同时看到 Java runtime、Java 8 bytecode target、Bukkit version、legacy/modern 判定
- PlaceholderAPI present 路径：在 1.20.1 diagnostics 中确认 `/lmcore runtime eval bot_player {papi:%lmcore_server_id%}` 输出 `original={papi:%lmcore_server_id%}` 且 `value=<cellId>`；当前 `plugin.yml` 对 PlaceholderAPI 是硬依赖，缺失路径应按插件加载失败处理，不写成运行时降级
- Redis pub/sub 路径：在 1.20.1 diagnostics 中确认 `/lmcore redis selftest lmcore.selftest.diagnostics` 输出 `Redis selftest PASS`、`topic=lmcore.selftest.diagnostics`、`received=true`；旧 1.12.2 diagnostics 如果未使用 `-UseDevStackConfig`，可通过 `-RunRedisSelftest` 显式开启该断言
- Runtime selftest 路径：在 1.20.1 diagnostics 中确认 `details.runRuntimeSmoke=true`，`/lmcore runtime selftest bot_player` 输出 `Runtime selftest PASS`、`expression=true`、`rule=true`、`action.validate=true`、`cost.validate=true`、`reward.validate=true`、`execution.validate=true`、`execution.execute=true`、`unsupported-blocked=true` 和 `side-effects=message-only`；该命令不会执行经济扣款或发奖，只发送一条安全 message
- PlayerState V2 本体 selftest 路径：在 1.20.1 diagnostics 中确认 `details.runPlayerStateSmoke=true`，`/lmcore playerstate selftest bot_player` 输出 `PlayerState selftest PASS`、`state-key=lmcore-selftest`、`ensure=READY`、`save=SUCCESS`、`flush=true`、`release=true`、`persisted=true`、`cleanup=true`；该命令只注册/复用 LmCore 内部诊断 handle，不调用 `releaseAll` 释放同玩家业务 handle
- 真实下游 PlayerState handle 路径：`LMMasterLoot/masterloot-player-state` 可用 `-RunLMMasterLootSmoke -ExtraPluginJars 'F:/360下载/PlaceholderAPI-2.11.6.jar','F:/mcplugins/LMMasterLoot/target/masterloot-1.1.0.jar' -ExtraPluginDataDirs LMMasterLoot -SkipChatSmoke` 临时部署验证；判据是 `/lmml list`、`/lmcore playerstate status bot_player`、`/lmml count bot_player test reset/add 1/add 0` 均通过，且 MySQL `lmml_player_state.draw_count=1`。该 smoke 覆盖真实下游 handle 的 ensure/save/persist/readback
- LMMasterLoot GUI 抽奖闭环：在 `F:/mcplugins/LMMasterLoot` 执行 `powershell -NoProfile -ExecutionPolicy Bypass -File "scripts/Invoke-LMMasterLootGui1201Smoke.ps1" -CellId cell-08 -SkipBuild -Json`；判据为 JSON `ok=true`，命令列表包含 `ply look bot_player money` 的 `100` 与 `90`，GUI 打开列表 slot 10 和奖池 slot 39，背包出现 `minecraft:diamond` / `GUI1201_LIMITED_REWARD`，数据库证据包含 `state ... gui1201 ... draw_count=1`、`claimed gui1201 GUI1201_LIMITED_REWARD 1`、`wins 1`。该脚本会临时把 PlayerCurrency `storage.yml` 指向 dev-stack MySQL，并在 cleanup 恢复 PlayerCurrency 目录、删除诊断库、stop/release cell
- 配置默认值迁移路径：在 1.20.1 diagnostics 中确认 `details.runConfigDefaultsSmoke=true`，`configDefaultsSmoke.startup.ok=true` 且 `afterReload.ok=true`；当前 fixture 会保留 `ai.user-agent=codex-config-defaults-smoke` 并删除 `log-cleanup` 块，判据是旧值不被覆盖且 `log-cleanup.enabled=true`、`retention-days=15`、`interval-hours=24` 被补回
- ItemService 路径：在 1.20.1 diagnostics 中确认 `details.runItemServiceSmoke=true`，`/lmcore item selftest bot_player DIAMOND` 输出 `Item selftest PASS`；`/lmcore item resolve bot_player mm-lmcore_missing_probe*1` 和 `ni-lmcore_missing_probe*1` 在 MythicMobs / NeigeItems 缺失时返回 `plugin is missing or disabled`，证明软依赖缺失可诊断且不阻断 LmCore。外部库专项可用 `-ExtraPluginJars "F:/360下载/Mythicmobs-4.11.1.jar" -ExtraPluginDataDirs MythicMobs -ExpectMythicMobsItemState item-not-found` 验证旧 MythicMobs API 可达，用 `MythicMobs-5.1.4.jar` 加 `-ExpectMythicMobsItemState api-incompatible` 验证 5.x API 变化降级，用 `NeigeItems-1.15.21.jar -ExtraPluginDataDirs NeigeItems -ExpectNeigeItemsItemState api-incompatible` 验证 NeigeItems 在 Arclight 1.20.1 下的 LinkageError 会被收敛为可诊断失败；NeigeItems 成功解析 fixture 使用 `-ExtraPluginJars "F:/360下载/PlaceholderAPI-2.11.6.jar","F:/360下载/NeigeItems-1.14.27.jar" -ExtraPluginDataDirs NeigeItems -ExpectMythicMobsItemState missing -ExpectNeigeItemsItemState success -NeigeItemsProbeExpression 'ni-ExampleItem::{}*1' -NeigeItemsExpectedItemId ExampleItem`，判据为 `provider=ni`、`id=ExampleItem`、`stacks=1`；Arclight latest 负向 fixture 使用 `-ExtraPluginJars "F:/360下载/PlaceholderAPI-2.11.6.jar","F:/360下载/NeigeItems-1.21.151.jar" -ExtraPluginDataDirs NeigeItems -ExpectMythicMobsItemState missing -ExpectNeigeItemsItemState api-incompatible -NeigeItemsProbeExpression 'ni-ExampleItem::{}*1'`，判据为 diagnostics `ok=true` 且聊天输出包含 `NeigeItems item API incompatible`。Paper 1.20.1 + NeigeItems latest 发放专项使用 `powershell -NoProfile -ExecutionPolicy Bypass -File "scripts/Invoke-Paper1201NeigeItemsSmoke.ps1" -CellId cell-08 -SkipBuild -Json`；脚本会临时部署 `paper-1.20.1-196.jar`、`PlaceholderAPI-2.11.6.jar`、`NeigeItems-1.21.151.jar`，并用 `-SeedNeigeItemsDefaultData` 从 NI jar 解出默认数据。通过判据为 JSON `ok=true`，`seedExtracted` 包含 `Items/ExampleItem.yml`，`lmcore item resolve bot_player ni-ExampleItem::{}*1` 输出 `provider=ni` / `id=ExampleItem` / `stacks=1`，`lmcore item give-selftest bot_player ni-ExampleItem::{}*1` 输出 `Item give selftest PASS`、`given=1`、`dropped=0`、`cleanup=1`。普通 `ni-ExampleItem*1` 仍不是通过表达式；Arclight 上 NI 1.21.x 仍按插件自身平台兼容阻塞处理
- EconomyService 路径：在 1.20.1 diagnostics 中确认 `details.runEconomySmoke=true`，`/lmcore economy selftest bot_player vault player_points player_currency:money` 输出 `Economy selftest PASS`，且 `player_currency:money` 行包含 `provider=player_currency` 与 `available=true`。`cell-06` 已通过 Vault + XConomy provider present；PlayerPoints present 可用 `-ExtraPluginJars F:/minecraft/server/paper-1.12.2/plugins/PlayerPoints-3.2.5.jar -ExpectPlayerPointsPresent` 临时 fixture 验证。该 selftest 仍是只读，不扣款、不发钱
- ChatService 路径：在 1.20.1 diagnostics 中确认 `details.runChatSmoke=true`，`/lmcore chat selftest bot_player lmcore-chat-fallback-diagnostics` 输出 `Chat selftest PASS`、`PlayerChat=missing`、`bukkit-fallback=true`、`captured=true`、`type=PUBLIC` 和探针 message；该判据只证明 Bukkit fallback。PlayerChat present 路径使用 `-RunPlayerChatPresentSmoke -SkipChatSmoke -ExtraPluginJars F:/minecraft/server/paper-1.12.2/plugins/PlayerChat-3.3.3.jar`，断言 `/lmcore chat playerchat-selftest ...` 输出 `PlayerChat selftest PASS`、`channel=true`、`type=CHANNEL`、`tell=true` 和 `type=TELL`
- `/lmcore cleanlogs`：确认能手动触发清理，并且只影响 `logs/` 目录直系超期日志
- `/lmcore reload`：确认旧 `config.yml` 会补入新默认项，但不会覆盖已有值；1.20.1 diagnostics 已覆盖启动与 reload 后两次磁盘断言
- 如果改了 `waterfall-bridge`：确认代理控制台 `/lmcorebridge status` 能看到 proxy/runtime identity，后端服仍能正确拿到桥接返回的 `serverId` 和 `serverGroup`
- 如果改了玩家状态转服屏障：确认两端 `channel` 一致，默认 `lmcore:ps`；它在 Spigot API 1.12.2 下满足 `length <= 20`，并满足 1.13+ 命名空间格式
- 如果改了 Waterfall/Lightfall/BC 转服 smoke：先跑 `powershell -NoProfile -ExecutionPolicy Bypass -File "scripts/Test-WaterfallBridgeSmoke.ps1"`，再按需要跑 `scripts/Invoke-WaterfallBridgeSmoke.ps1 -Scenario success|source-timeout`
- Lightfall modern smoke 的 `success` 判据：JSON `ok=true`、`observedState=transfer-succeeded`，代理日志出现 source 和 target 两个 `ServerConnector`；`source-timeout` 判据：JSON `ok=true`、`observedState=transfer-cancelled`，日志出现 `blocked transfer ... source server did not acknowledge`，且阻断后没有 target `ServerConnector`
- Lightfall modern smoke 收尾必须确认端口 `25615/38130/38131/25625/38140/38141/25645` 无监听，`cell-06/cell-07` lease 为 `locked=false`，临时 client mod、target `PlaceholderAPI-2.11.6.jar`、helper、launcher、Lightfall 临时 jar 和临时 BC config 均不存在
- smoke 脚本部署/恢复 jar 时必须按二进制快照处理；`scripts/Test-WaterfallBridgeSmoke.ps1` 已覆盖该回归，防止把 jar 当 UTF-8 文本恢复导致损坏。该脚本也覆盖 modern `source-timeout` dry-run 关键字段，改 bridge wrapper 后应优先跑它

# Windows 注意事项
- PowerShell 中执行批处理优先使用 `npm.cmd` 或 `gradlew.bat` / `mvn`
- 不在同一条命令里混用 PowerShell、cmd 和 Git Bash 语法
