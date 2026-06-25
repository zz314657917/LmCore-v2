---
title: Project Timeline
type: timeline
repo: LmCore-v2
last_verified: 2026-06-22
---


## 2026-06-25 19:10 +08:00 - Redis / AI 生产风险加固批次

- 当前阶段：在 1.20.1 本体迁移收口后，处理生产环境中容易放大事故的安全与稳定性风险。
- 本段重点：RedisEventService 不再只信任 Redis 发布者；AI 同步接口不再允许 Bukkit 主线程阻塞，并补请求/响应资源预算。
- 已完成：`5960970 fix: harden redis event dispatch` 增加 Redis envelope 协议版本、可选 HMAC 签名、弱签名密钥禁用、消息/载荷/topic/eventId/timestamp 校验、重复 eventId 缓存、同步分发积压上限、精确 topic 索引和 reload/shutdown 等待旧 subscriber 退出；发布边界会补齐 eventId、规范化 topic 和当前 timestamp。`fe76d54 fix: guard ai sync calls and response size` 保留 `AiService` 公共接口，但同步 `chat(...)` 会拒绝 Bukkit 主线程调用，`chatAsync(...)` 改用 `LmCore-Ai-*` 有界线程池，并限制消息数量、单条/总长度、temperature、max tokens 和响应体字节数。
- 验证记录：Redis 批次提交前 `mvn "-Dtest=DefaultRedisEventServiceTest,RedisEventEnvelopeTest,RedisTopicRoutingRulesTest,LmCoreCommandTest" test` 通过 42 tests；AI 批次提交前后 `mvn "-Dtest=DefaultRedisEventServiceTest,RedisEventEnvelopeTest,RedisTopicRoutingRulesTest,DefaultAiServiceTest,LmCoreCommandTest" test` 通过 51 tests；`git diff --check` 无 whitespace error，仅 Git 的 LF/CRLF warning。
- 未覆盖：本轮按用户要求未跑真实服务器/test-cell/真实 Redis/真实 AI provider smoke；Redis 签名默认仍是可选以保持现有部署兼容，生产应配置强 secret、Redis ACL/TLS/网络隔离并轮换密钥；AI HTTPS/目标域名 allowlist 和连接池 HTTP client 仍是后续增强项。
- 下一步：如要进入部署验证，先构建并部署到 1.20.1 dev 服，再用 `/lmcore status`、`/lmcore redis selftest <topic>` 和 `/lmcore testai <prompt>` 做人工 smoke；涉及生产 Redis signing 时先准备环境变量或只读密钥文件。


## 2026-06-22 17:25 +08:00 - 最终门禁刷新与 README 1.20.1 支持声明收口

- 当前阶段：`LmCore-v2` 1.12.2 能力到 1.20.1 的本体迁移进入收口状态，README 已从“尽量保持向高版本兼容”改为“1.20.1 已验证运行矩阵”。
- 本段重点：在 Paper + NeigeItems latest 发放 PASS 后，刷新脚本门禁、主工程/bridge 单测、package 和静态检查，并同步 README、`knowledge/13-compatibility-1.20.1-plan.md`、`knowledge/05-current-focus.md`、`knowledge/03-build-and-verify.md`、`knowledge/tasks/current-task.md`。
- 已完成：README 声明插件字节码目标 Java 8、1.12.2 legacy 基线、1.20.1 已验证运行矩阵和 1.20.1 服务端 Java 17 运行时；NeigeItems 写成 Paper 1.20.1 成功、Arclight 1.20.1 负向可诊断，不扩大为全表达式/全平台支持。
- 关键决策：用户提供的 `F:/360下载/lightfall (1).jar` 仍按 Lightfall 代理服务端本体处理；只有用户另给真正代理插件时才需要追加 `Lightfall + LmCoreWaterfallBridge + 该插件` 共存 smoke。
- 验证记录：`scripts/Test-LmCoreDiagnosticsHelpers.ps1`、`scripts/Test-WaterfallBridgeSmoke.ps1`、`scripts/Test-PlayerStateV2ReleaseSmoke.ps1` 均通过；主工程针对性单测 50 tests 通过；bridge 针对性单测 13 tests 通过；`mvn test` 通过 147 tests；`mvn -f waterfall-bridge/pom.xml test` 通过 13 tests；`mvn package -DskipTests` 与 `mvn -f waterfall-bridge/pom.xml package -DskipTests` 均通过；`git diff --check` 无 whitespace error，仅 LF/CRLF warning。
- 遗留问题：更多生产下游/支付 provider GUI 闭环、用户真正代理插件共存 smoke、更宽的 NeigeItems 生产配置矩阵仍是增强项，不再是 LmCore 本体迁移完成的前置阻塞。
- 下一步：做 completion audit，若无新的必需项，则可把 active goal 标记为完成；后续增强应作为独立任务推进。


## 2026-06-22 17:15 +08:00 - Paper 1.20.1 + NeigeItems latest 发放 smoke PASS

- 当前阶段：继续推进 `LmCore-v2` 1.20.1 迁移发布收口，本段把 NeigeItems 发放从 Arclight 阻塞转为 Paper 1.20.1 可验证 PASS。
- 本段重点：新增 `scripts/Invoke-Paper1201NeigeItemsSmoke.ps1`，使用临时 Paper server、`PlaceholderAPI-2.11.6.jar`、`NeigeItems-1.21.151.jar`，并从 NI jar 解出默认数据；保留 Arclight 与 Paper 平台差异，不把结论写宽。
- 已完成：`scripts/Invoke-Paper1201NeigeItemsSmoke.ps1 -CellId cell-08 -SkipBuild -Json` 返回 `ok=true`；`lmcore item resolve bot_player ni-ExampleItem::{}*1` 输出 `provider=ni, id=ExampleItem, amount=1, stacks=1`；`lmcore item give-selftest bot_player ni-ExampleItem::{}*1` 输出 `Item give selftest PASS`、`given=1`、`dropped=0`、`cleanup=1`。
- 关键决策：Paper 1.20.1 + `NeigeItems-1.21.151 + ni-ExampleItem::{}*1` 可作为 latest 成功发放证据；Arclight 1.20.1 下同系列 NI 仍作为 api-incompatible 负向 fixture；普通 `ni-ExampleItem*1` 仍不是通过表达式。
- 验证记录：结果 JSON 保留在 `F:/minecraft/test-cells/tmp-paper-1201-neigeitems/last-paper-ni-smoke.json`，`seedExtracted=13` 且样本包含 `Items/ExampleItem.yml`；`scripts/Test-LmCoreDiagnosticsHelpers.ps1` 通过，覆盖 diagnostics AST、`ops.json` array 写法、NI fixture 默认数据和 Paper NI smoke 脚本契约。
- 遗留问题：最终 Maven/脚本门禁和 README/知识库支持声明仍需刷新；用户如果提供真正代理插件，仍需补 `Lightfall + LmCoreWaterfallBridge + 该插件` 共存 smoke。
- 下一步：同步知识库口径后补跑 `mvn` / bridge / diagnostics helper / `git diff --check` 等发布门禁，再做 completion audit。

## 2026-06-22 15:50 +08:00 - PlayerState V2 release smoke 完整 PASS，发布级门禁卡点收口

- 当前阶段：继续推进 `LmCore-v2` 1.20.1 迁移的发布级收口；本轮把上一轮因默认 MariaDB `127.0.0.1:3306` 未启动而失败的 `Invoke-PlayerStateV2ReleaseSmoke.ps1` 改用 dev-stack `127.0.0.1:3307` 临时 MySQL client ini 复跑。
- 脚本加固：`scripts/Invoke-TestCellLmCoreDiagnostics.ps1` 对 diagnostics JSON 摘要里的 `recentMessages` 做 JSON-safe 清洗，避免聊天尾部乱码/控制字符打坏跨脚本 JSON；`scripts/Invoke-PlayerStateV2ReleaseSmoke.ps1` 子脚本执行改为 `.NET Process` 显式重定向 stdout/stderr 和 UTF-8 解码，增加 JSON 对象提取 fallback，并对 BC runtime smoke 步骤加最多一次重试来抵抗 bot 连接 BC 的瞬时波动；`scripts/Test-PlayerStateV2ReleaseSmoke.ps1` 增加前缀噪声用例。
- 验证记录：dev-stack preflight 显示 Docker daemon、MySQL `127.0.0.1:3307`、Redis `127.0.0.1:6380` 均 healthy；`powershell -NoProfile -ExecutionPolicy Bypass -File "scripts/Test-PlayerStateV2ReleaseSmoke.ps1"` 通过；单跑 `scripts/Invoke-TestCellLmCoreDiagnostics.ps1 -SkipBuild -Json -CellId cell-02 -MySqlClientConfigPath <temp-dev-stack-ini>` 返回 `ok=true`；最终 `scripts/Invoke-PlayerStateV2ReleaseSmoke.ps1 -SkipBuild -Json -MySqlClientConfigPath <temp-dev-stack-ini>` 返回 `ok=true`，`schemaOk=true`、`bridgeContractOk=true`、`bcSuccessObserved=transfer-succeeded`、`bcSourceTimeoutObserved=transfer-cancelled`、`diagnosticsOk=true`，cleanup 中 `deploymentRestored/databaseDropped/diagnosticDatabaseDropped/leaseReleased` 均为 `true`。
- 运行中插曲：曾出现一次 `bcSuccess` 的 `Bot failed to connect to BC`，单独复跑 `scripts/Invoke-WaterfallBridgeSmoke.ps1 -SkipBuild -UseTestCellBc -Json -Scenario success -PlayerName Bot -TargetServer cell-03` 返回 `ok=true`，判定为 test-cell/BC 连接波动；也曾遇到 Docker daemon 短暂不可用，已通过 `F:/mcplugins/dev-stack/scripts/Start-LmDevStack.ps1` 恢复并重新确认 healthy。
- 收尾记录：复查 `25570/25575/25585/25595/25605/25645/38080/38081/38090/38091/38100/38101/38110/38111/38120/38121` 均无监听；`cell-01..05` 均 `locked=false`；无遗留 `java/javaw/cmd` test-cell 进程；`TestCellBcBridgeHelper.jar`、`start-bc-backend-cell-02.cmd`、`start-bc-backend-cell-03.cmd` 均不存在；`%TEMP%` 中 `lmcore-release-mysql-client-*.ini` 计数为 0。
- 当前结论：发布级 PlayerState V2 release smoke 已从待复跑项变为已通过证据；1.20.1 README 正式支持声明仍需等待 NeigeItems 成功发放 fixture、用户如提供真实代理插件时的共存 smoke，以及最终文档收口。

## 2026-06-22 14:20 +08:00 - 1.20.1 迁移范围澄清与 release wrapper 门禁补跑

- 当前阶段：继续推进 `LmCore-v2` 1.12.2 能力到 1.20.1 / Arclight 的迁移，但明确边界不是全量迁移所有依赖 LmCore 的 1.12.2 业务插件。
- 范围口径：主线是 `LmCore-v2` 本体、`waterfall-bridge`、核心能力矩阵和发布级证据；下游插件只作为代表性运行态样本。`LMMasterLoot` 已覆盖真实 PlayerState handle、GUI 抽奖、扣款、发奖、claimed 和 win_records；`LmVIP` / `LmBattlePass` 如后续使用，也只补特定 LmCore 能力证据。
- 完成度口径：按本体与 bridge 的 1.20.1 运行能力估算约 80%；按 README 可正式声明完整支持的发布级标准约 65-70%。剩余主要是 NeigeItems 成功发放 fixture、发布级门禁复跑、用户真实代理插件共存 smoke 和文档声明收口。
- 已补验证：`powershell -NoProfile -ExecutionPolicy Bypass -File "scripts/Test-PlayerStateV2ReleaseSmoke.ps1"` 通过，输出 `Player-state V2 release smoke script tests passed.`；该脚本只验证 release smoke wrapper 契约，不启动真实 test-cell。
- 收尾记录：复查 1.12.2/1.20.1 test-cell 相关端口无监听，匹配 `test-cells/server-cell/BlackBoxProTestCells/LmBattlePass/gradle` 的 `cmd/java/javaw/powershell` 进程无残留。
- 下一步：不要继续扩大为全量下游迁移；优先在 `LmCore-v2` 本体范围内补发布级门禁、NeigeItems 可运行 fixture 或用户提供真实代理插件后的共存 smoke。

## 2026-06-22 13:45 +08:00 - 当前工作树门禁刷新，modern source-timeout dry-run 契约加固

- 当前阶段：继续推进 `LmCore-v2` 1.20.1 迁移，先重新锚定当前脏工作树的构建、单测和核心运行态证据，再补一个低成本 bridge 脚本契约保护。
- 本段重点：不重复跑已覆盖充分的 Lightfall 真实 smoke；只在 `scripts/Test-WaterfallBridgeSmoke.ps1` 增加 modern `source-timeout` dry-run 断言，确保 `BackendProfile modern-1201 + UseTestCellBc` 同时保留 source no-ack 故障注入、`proxyTimeoutMs=1000`、`ConnectToBcTimeoutSec=10` 和 `PlaceholderAPI*.jar` 依赖预览。
- 已完成：`mvn test` 通过 147 tests；`mvn -f waterfall-bridge/pom.xml test` 通过 13 tests；`mvn package -DskipTests` 通过并复制主插件到本地 Paper 插件目录；`scripts/Test-WaterfallBridgeSmoke.ps1` 通过。新增断言首次发现 PowerShell JSON 单值数组会反序列化为字符串，已把断言改为直接比较字符串。
- 运行态记录：dev-stack preflight 显示 Docker daemon、MySQL `127.0.0.1:3307`、Redis `127.0.0.1:6380` 均可用；`scripts/Invoke-TestCellLmCoreDiagnostics.ps1 -CellId cell-06 -CellConfigPath F:/mcplugins/BlackBoxPro-dev-2.0/scripts/test-cells/cells-1201.json -SkipBuild -UseDevStackConfig -Json` 返回 `ok=true`，自动覆盖 Redis selftest、Runtime selftest、PlayerState selftest、配置默认补齐、Chat fallback、ItemService native/missing、Economy readonly 等基础矩阵。
- 收尾记录：diagnostics cleanup 显示 `deploymentRestored=true`、`cellStopped=true`、`leaseReleased=true`、`diagnosticDatabaseDropped=true`、`tempMySqlClientConfigRemoved=true`；独立复查 `cell-06` status 为未运行，端口 `25615/38130/38131` 无监听，`%TEMP%` 无 `lmcore-mysql-client-*.ini`，无匹配 test-cell `cmd/java/javaw` 进程。
- 当前结论：当前工作树仍可作为 1.20.1 后续迁移基线；bridge 侧主风险已覆盖到脚本契约与真实 smoke，下一步更有价值的是 NeigeItems 可运行 fixture、更多真实下游/支付 GUI 闭环，或用户提供具体代理插件后的共存 smoke。

## 2026-06-22 13:30 +08:00 - NeigeItems-Kotlin 最新版矩阵确认，latest 在 Arclight 1.20.1 为可诊断 incompatible

- 当前阶段：继续补 `LmCore-v2` 1.20.1 Phase 2 的 NeigeItems fixture，确认用户指出的 `ankhorg/NeigeItems-Kotlin` 是否为 NI 最新来源，并尝试寻找可用于 1.20.1 发放 smoke 的版本。
- 已确认：GitHub API 查询 `ankhorg/NeigeItems-Kotlin` releases，latest 为 `1.21.151`，发布时间 `2026-06-19`，服务端运行包资产为 `NeigeItems-1.21.151.jar`；同仓库近期候选包括 `1.21.150`、`1.21.149`、`1.21.142`。这些 jar 均下载到 `F:/360下载`，不进入仓库；运行态 smoke 应使用运行包，不使用 `*-api.jar`。
- 下载记录：`NeigeItems-1.21.151.jar` SHA256 `4D91EAD56CEC18F58CB8BC7876C0B2C405D4BDB9FE86E378A587DBBDCE9D336C`；`1.21.150` SHA256 `230E8E4DFFA148A1F5DA4DFAE99EDA20405C83D5DD69FF918A288185C3F8847C`；`1.21.149` SHA256 `D3301F354ED1521C9B2EBCEA8F23B8609574CD52F47845F09A8D922C7842318B`；`1.21.142` SHA256 `ABD529B7304DF63780366B9252382378145A4F697DEC35A3D3AF318F90FA0758`。
- 运行态记录：`cell-08` / Arclight 1.20.1 中，`NeigeItems-1.21.151.jar` 以 `-ExpectNeigeItemsItemState api-incompatible -NeigeItemsProbeExpression 'ni-ExampleItem::{}*1'` 运行 diagnostics 返回 `ok=true`，证明 LmCore 对最新 NI 的失败能收敛为可诊断 `NeigeItems item API incompatible`，核心能力不中断。
- 失败证据：`1.21.151`、`1.21.149`、`1.21.142` 日志均出现 NI 自身 `NBT pre-requisite library failed to load`，并提示不支持 Mohist/Catserver/Arclight 等混合端，随后 `ClassScanner` 为 null；`1.21.150` / `1.21.149` 只读 resolve `ni-ExampleItem::{}*1` 失败为 `ItemConfigManager.<init>` 的 `plugin` 参数为 null。该问题属于 NI 在当前 Arclight test-cell 的初始化/平台兼容问题，不是 LmCore adapter 首要修复点。
- Lightfall 边界同步：`F:/360下载/lightfall (1).jar` 静态元数据是 `Main-Class: net.md_5.bungee.Bootstrap`，无 `plugin.yml` / `bungee.yml`，它是 Lightfall/BC 代理服务端 jar，不是要额外放入代理 `plugins/` 的 BC 端插件；已有 Lightfall 代理 runtime smoke 覆盖其本体兼容。只有用户后续提供真正带 `bungee.yml`/`plugin.yml` 且影响转服事件、plugin message、routing 或加载顺序的代理插件时，才需要追加共存 smoke。
- 收尾记录：所有 `cell-08` diagnostics 均完成 deployment restore、cell stop/release、diagnostic DB drop 和临时 MySQL ini 删除；复查 `cell-08` lease 为 `locked=false`，端口 `25635/38150/38151` 无监听，临时 `NeigeItems` 数据目录和 `NeigeItems-1.21.*.jar` / `PlaceholderAPI-2.11.6.jar` 均不存在。
- 当前结论：从 `ankhorg/NeigeItems-Kotlin` 下载最新 NI 方向正确，但 `1.21.151/150/149/142` 当前不能作为 Arclight 1.20.1 成功 fixture；`1.21.151` 可作为 latest api-incompatible 负向 fixture。不要把该矩阵写成 LmCore NI 发放 PASS，也不建议由 LmCore shade/注入或伪造 NI 的运行依赖。

## 2026-06-22 12:38 +08:00 - NeigeItems give-selftest 工具就绪且容量预检已加固，fixture BLOCKED

- 当前阶段：继续补 `LmCore-v2` 1.20.1 Phase 2 的 NeigeItems 真实发放证据。
- 已完成：新增 `/lmcore item give-selftest <玩家> <mm-|ni-表达式>`，命令先走只读 `resolveLibraryItem(...)` 并模拟背包容量；容量不足时先失败，避免底层 `giveLibraryItem(...)` 产生 leftovers 掉落。容量足够后再走真实 `ItemService.giveLibraryItem(...)`，并按逐槽位背包差分清理新增物品。`scripts/Invoke-TestCellLmCoreDiagnostics.ps1` 新增显式 `-RunNeigeItemsItemGiveSmoke`，不会随 `-UseDevStackConfig` 自动打开。
- 验证记录：`mvn -Dtest=LmCoreCommandTest,ItemLibraryExpressionParserTest test` 曾通过 36 tests；容量预检加固后 `mvn -Dtest=LmCoreCommandTest test` 通过 33 tests，`mvn test` 通过 147 tests，`mvn package -DskipTests` 通过并复制本地 Paper 插件，PowerShell AST 解析 diagnostics 脚本 `errorCount=0`，`git diff --check` 通过且仅 LF/CRLF warning。两次 `cell-08` 真实 smoke 均完成 cleanup：deployment restore、cell stop/release、diagnostic DB drop、临时 MySQL ini 删除；复查 `cell-08` lease 为 `locked=false`，端口 `25635/38150/38151` 无监听。
- BLOCKED 证据：`NeigeItems-1.14.27 + ni-ExampleItem::{}*1` 在只读 resolve 曾经 PASS，但真发放 smoke 输出 `Item give selftest FAIL: give failed: NeigeItems item API incompatible: com.alibaba.fastjson2.JSON`。服务端日志显示 TabooLib 尝试下载 `org.jetbrains.kotlin:kotlin-stdlib-common:2.4.0`，Maven Central / Aliyun 均无该 jar，导致 `fastjson2` 运行依赖未注入。
- 当前结论：LmCore 发放诊断、容量预检与背包清理工具已就绪；当前 NeigeItems 1.14.27 fixture 缺完整运行依赖，真实发放链路不能写成 PASS。本地 `cell-08/libs` 已有 `fastjson2-2.0.9.jar`、`fastjson2-kotlin-2.0.9.jar`、`kotlin-stdlib-2.4.0.jar`，但缺 `kotlin-stdlib-common-2.4.0.jar`，且该 Maven 坐标是 POM-only，不应伪造 jar 或由 LmCore shade/注入依赖。下一步需要换一个面向 1.20.1 且依赖完整的 NeigeItems fixture 后再复跑 `-RunNeigeItemsItemGiveSmoke`。

## 2026-06-22 11:58 +08:00 - NeigeItems fixture 与 Lightfall 边界收口

- 当前阶段：继续收口 `LmCore-v2` 1.20.1 Phase 2 证据与文档口径，重点关闭 NeigeItems 成功解析 fixture，并回答用户关于 Lightfall/BC 端插件共存的边界。
- 本段重点：`scripts/Invoke-TestCellLmCoreDiagnostics.ps1` 已支持 `-ExpectNeigeItemsItemState success`、`-NeigeItemsProbeExpression`、`-NeigeItemsExpectedItemId`，JSON 命令摘要保留 `recentMessages`，便于失败时定位聊天原因。
- 已完成：`cell-08` / Arclight 1.20.1 临时部署 `PlaceholderAPI-2.11.6.jar` 与 `NeigeItems-1.14.27.jar` 后，`ni-ExampleItem::{}*1` 返回 `provider=ni`、`id=ExampleItem`、`amount=1`、`stacks=1`；同一轮 cleanup 完成 deployment restore、cell stop/release、诊断库删除和临时 MySQL ini 删除。
- 关键决策：成功结论只覆盖 `NeigeItems-1.14.27 + ni-ExampleItem::{}*1` raw params fixture；普通 `ni-ExampleItem*1` 在 `NeigeItems 1.14.27 / 1.15.2 / 1.14.18` 下仍诊断为 `UnsupportedOperationException` / API incompatible，且当前只验证只读 resolve，不宣称发放链路。
- 验证记录：`mvn -Dtest=ItemLibraryExpressionParserTest,LmCoreCommandTest test` 通过 32 tests；`mvn test` 通过 140 tests；`mvn -f waterfall-bridge/pom.xml test` 通过 13 tests；`scripts/Test-WaterfallBridgeSmoke.ps1` 通过；`mvn package -DskipTests` 通过；PowerShell AST 解析 diagnostics 脚本 `errorCount=0` 且脚本 ASCII-only。
- 遗留问题：用户具体 BC 端插件与 `LmCoreWaterfallBridge` / Lightfall 共存仍需等插件 jar/config 后单独 smoke；更多生产下游/支付 provider GUI 闭环、NeigeItems 发放链路和更多 LMMasterLoot 压测仍可继续加强。
- 下一步：如用户提供另一个代理端插件，扩展 bridge smoke 临时部署额外 proxy plugin 并验证 `Lightfall + LmCoreWaterfallBridge + 用户代理插件` 共存；否则优先补更多生产下游 GUI/支付 provider 或 NeigeItems 发放链路。

## 2026-06-22 11:12 +08:00 - LMMasterLoot 1.20.1 GUI e2e PASS

- 当前阶段：继续补 `LmCore-v2` 1.20.1 Phase 2 真实下游完整闭环证据，本轮从 `/lmml count` handle smoke 推进到 LMMasterLoot GUI 抽奖 e2e。
- 本段重点：`F:/mcplugins/LMMasterLoot/scripts/Invoke-LMMasterLootGui1201Smoke.ps1` 新增 1.20.1 GUI smoke，临时部署 `LmCore.jar`、`LMMasterLoot.jar`、`PlaceholderAPI-2.11.6.jar`，构造受控 `gui1201` 奖池，并通过 BlackBoxPro 1.20.1 container state / `click_slot` 执行列表 slot 10 与单抽 slot 39。
- 已完成：GUI smoke 在 `cell-08` 返回 `ok=true`，覆盖 PlayerCurrency 余额设置与扣款 `100 -> 90`、奖励 `DIAMOND` 入背包、`lmml_player_state.draw_count=1`、`lmloot_claimed_records.claimed_count=1` 和 `lmloot_win_records` 记录数 `1`；同时确认 `LMMasterLoot/masterloot-player-state local=READY`。
- 关键决策：PlayerCurrency 1.3.0 在 Arclight 1.20.1 下 SQLite 写入会触发 Hikari 连接池超时，smoke 脚本临时把 PlayerCurrency `storage.yml` 指向 dev-stack MySQL，并在 cleanup 恢复整个 `plugins/PlayerCurrency` 目录；这属于测试环境适配，不改变 LMMasterLoot 通过 LmCore EconomyService 扣款的业务边界。
- 验证记录：`LMMasterLoot mvn -Dtest=MaterialCompatTest,RollHandlerTest test` 通过 5 tests；`mvn test` 通过 19 tests；`mvn package -DskipTests` 通过；`Invoke-LMMasterLootGui1201Smoke.ps1` PowerShell AST `errorCount=0` 且脚本为 ASCII-only；dev-stack preflight MySQL `127.0.0.1:3307` / Redis `127.0.0.1:6380` healthy；GUI smoke `ok=true`。
- 收尾记录：`cell-08` stop/release 成功，端口 `25635/38150/38151` 无监听，lease `locked=false`，PlayerCurrency `storage.yml` 已恢复 SQLite，诊断库和临时 MySQL client ini 已删除。
- 遗留问题：真实 NeigeItems 成功解析 fixture 已在后续 11:58 记录补齐；用户具体 BC 端插件与 bridge / Lightfall 共存仍未验证；LMMasterLoot 如需更强保证，可补多轮 / 多玩家 claimed 压测和更多生产奖池资源审阅。

## 2026-06-22 10:14 +08:00 - LMMasterLoot 1.20.1 下游 handle smoke PASS

- 当前阶段：继续补 `LmCore-v2` 1.20.1 Phase 2 真实下游业务 handle 证据，本轮选择 `LMMasterLoot/masterloot-player-state` 做第一条 e2e 样本。
- 本段重点：`scripts/Invoke-TestCellLmCoreDiagnostics.ps1` 新增 `-RunLMMasterLootSmoke`，在 1.20.1 `cell-08` 临时部署 `LMMasterLoot` 与 `PlaceholderAPI`，通过真实 `/lmml count` 命令驱动业务 handle 写入 LmCore PlayerState。
- 已完成：首次 smoke 暴露 LMMasterLoot `plugin.yml` 的 `api-version: '1.12'` 会在 Arclight/Paper 1.20.1 报 `Unsupported API version 1.12`，已在 LMMasterLoot 仓库删除该行；复跑后 `/lmml list`、`/lmcore playerstate status bot_player`、`/lmml count bot_player test reset/add 1/add 0` 均通过，MySQL 直查 `lmml_player_state.draw_count=1`。
- 关键决策：本轮只把 `/lmml count` 作为真实下游 PlayerState handle e2e 样本，不把它写成 LMMasterLoot GUI 抽奖完整支持；后续 11:12 记录已补 GUI 抽奖、扣款、发奖、claimed 和 win_records 专项。
- 验证记录：`LmCore-v2 mvn package -DskipTests` 通过；`LMMasterLoot mvn package -DskipTests` 通过；`LMMasterLoot mvn test` 通过 16 tests；PowerShell AST 解析 `Invoke-TestCellLmCoreDiagnostics.ps1` 为 `errorCount=0`；`Invoke-TestCellLmCoreDiagnostics.ps1 -CellId cell-08 -CellConfigPath .../cells-1201.json -SkipBuild -UseDevStackConfig -SkipChatSmoke -RunLMMasterLootSmoke -ExtraPluginJars ... -ExtraPluginDataDirs LMMasterLoot -Json` 返回 `ok=true`，cleanup 为部署恢复、cell stop/release、诊断库删除和临时 MySQL client ini 删除均成功。
- 遗留问题：真实 NeigeItems 存在物品成功解析已在后续 11:58 记录补齐；LMMasterLoot GUI 闭环已在后续 11:12 记录补齐，但更多生产奖池资源审阅和多轮 claimed 压测仍可继续加强；用户具体 BC 端插件与 `LmCoreWaterfallBridge` / Lightfall 共存仍未验证。
- 下一步：优先补 LMMasterLoot GUI 抽奖完整链路或用户具体 BC 端插件共存 smoke；如补 GUI，先处理 1.20.1 材质兼容，再设计扣款/发奖/claimed/win_records 可回滚证据。

## 2026-06-22 09:42 +08:00 - Bridge modern connect timeout 支持完成

- 当前阶段：继续收口 `LmCore-v2` 1.20.1 Lightfall / bridge smoke 工具链，本轮聚焦 modern bot 连接 BC 的 fast-fail timeout 参数。
- 本段重点：共享 `F:/mcplugins/BlackBoxPro-dev-2.0/scripts/test-cells/Run-TestCellBcSmoke.ps1` 新增 `-ConnectToBcTimeoutSec`，默认保持 legacy 45 秒；`scripts/Invoke-WaterfallBridgeSmoke.ps1 -BackendProfile modern-1201 -UseTestCellBc` 显式下传 10 秒。
- 已完成：LmCore wrapper 的 modern dry-run JSON 从 pending 改为 supported，输出 `connectToBcTimeoutSec=10`、`connectToBcTimeoutSecPending=false`、`connectToBcTimeoutSecStatus=supported`；`scripts/Test-WaterfallBridgeSmoke.ps1` 新增源码级断言，防止 wrapper 或共享脚本回退到未下传状态。
- 关键决策：不改共享 BlackBoxPro 脚本默认值，避免影响既有 1.12.2 / legacy BC smoke；10 秒只由 LmCore modern wrapper 显式传入。
- 验证记录：PowerShell AST 解析 `Invoke-WaterfallBridgeSmoke.ps1`、`Test-WaterfallBridgeSmoke.ps1`、`Run-TestCellBcSmoke.ps1` 均为 `errorCount=0`；`powershell -NoProfile -ExecutionPolicy Bypass -File scripts/Test-WaterfallBridgeSmoke.ps1` 通过；modern dry-run JSON 返回 `ok=true`、`connectToBcTimeoutSecPending=false`、`connectToBcTimeoutSecStatus=supported`。
- 遗留问题：本轮未重新启动真实 Lightfall / test-cell smoke；真实 NeigeItems 存在物品成功解析和真实下游业务 handle 已在后续 11:58 / 10:14 记录补齐；用户具体 BC 端插件共存仍未验证。
- 下一步：如继续 bridge 侧，可在 dev-stack preflight 后复跑一次 Lightfall modern `success` 或 `source-timeout` 真实 smoke；否则优先补下游业务 handle 1.20.1 e2e。

## 2026-06-22 09:23 +08:00 - 1.20.1 ItemService 外部库 smoke PASS

- 当前阶段：继续补 `LmCore-v2` 1.20.1 Phase 2 能力矩阵，本轮聚焦 MythicMobs / NeigeItems 外部物品库 present 与 incompatible 路径。
- 本段重点：修复 `NeigeItemsItemAdapter` / `MythicMobsItemAdapter` 对外部库 `LinkageError` 的处理，避免可选依赖类加载或初始化失败把 `/lmcore item resolve` 打成未处理异常；新增 `ExternalItemAdapterLinkageErrorTest` 覆盖 NeigeItems / MythicMobs 两个分支。
- 已完成：`cell-06` 临时安装 `NeigeItems-1.15.21.jar` 后验证 `NeigeItems item API incompatible`；临时安装 `MythicMobs-5.1.4.jar` 后验证 `MythicMobs item API incompatible`；临时安装 `Mythicmobs-4.11.1.jar` 后验证旧 API present 且探针物品返回 `MythicMobs item not found`。
- 关键决策：这些 smoke 只使用 `/lmcore item resolve` 只读解析，不发放物品；NeigeItems 1.15.21 在 Arclight 1.20.1 下 API class 可见但 `ItemManager` 初始化会触发 LinkageError，因此记录为 incompatible，而不是 present-success。
- 验证记录：`mvn -Dtest=ExternalItemAdapterLinkageErrorTest,ItemLibraryExpressionParserTest,LmCoreCommandTest test` 通过 34 tests；`mvn package -DskipTests` 通过；三轮 `scripts/Invoke-TestCellLmCoreDiagnostics.ps1 -CellId cell-06 -CellConfigPath .../cells-1201.json -SkipBuild -UseDevStackConfig -RunItemServiceSmoke -SkipChatSmoke -ExtraPluginJars ... -ExtraPluginDataDirs ... -Expect*ItemState ... -Json` 均返回 `ok=true`。
- 遗留问题：真实 NeigeItems 存在物品成功解析已在后续 11:58 记录补齐；用户具体 BC 端插件与 `LmCoreWaterfallBridge` / Lightfall 共存、真实下游业务 handle 的 1.20.1 e2e；README 仍不改成正式支持 1.20.1。共享 BlackBoxPro BC timeout 参数已在后续 09:42 记录中完成。
- 下一步：真实下游业务 handle 和 NeigeItems present-success 已在后续记录补齐；如继续 bridge 侧，优先等用户提供具体代理插件后补共存 smoke。

## 2026-06-22 08:45 +08:00 - 1.20.1 adapter present smoke PASS

- 当前阶段：继续补 `LmCore-v2` 1.20.1 Phase 2 能力矩阵，本轮聚焦 PlayerChat / Vault / PlayerPoints 适配器 present 路径和 bridge wrapper 契约收口。
- 本段重点：新增 `/lmcore chat playerchat-selftest <玩家> [message...]`，覆盖 PlayerChat `PlayerChannelChatEvent` 与 `PlayerChannelTellEvent` 反射事件；diagnostics 新增 `-ExtraPluginJars`、`-RunPlayerChatPresentSmoke`、`-ExpectVaultPresent`、`-ExpectPlayerPointsPresent`、`-SkipChatSmoke`。
- 已完成：`cell-06` 已验证 Vault + XConomy provider present；临时 `PlayerPoints-3.2.5.jar` fixture 已验证 PlayerPoints present；临时 `PlayerChat-3.3.3.jar` fixture 已验证 `PlayerChat selftest PASS`、`channel=true`、`type=CHANNEL`、`tell=true`、`type=TELL`。bridge wrapper dry-run JSON 当时已记录 modern `connectToBcTimeoutSec=10`，但仍标为 pending；该状态已在后续 09:42 记录中转为 supported。
- 关键决策：PlayerChat present 专项必须加 `-SkipChatSmoke`，因为 fallback smoke 的判据刻意要求 PlayerChat missing；bridge timeout 当时只作为 wrapper 期望说明，后续已补共享脚本实际支持。
- 验证记录：`mvn "-Dtest=LmCoreCommandTest" test` 通过 26 tests；`mvn test` 通过 138 tests；`mvn package -DskipTests` 通过；PowerShell AST `errorCount=0`；`scripts/Test-WaterfallBridgeSmoke.ps1` 通过；`git diff --check` 通过，仅有 LF/CRLF warning；1.20.1 diagnostics 的 Vault present、PlayerPoints present、PlayerChat present 两轮均返回 `ok=true`。
- 遗留问题：MythicMobs present/incompatible、NeigeItems present/incompatible 和真实下游业务 handle 已在后续 09:23 / 10:14 / 11:58 记录补齐；用户具体 BC 端插件与 `LmCoreWaterfallBridge` / Lightfall 共存仍未完成；README 仍不改成正式支持 1.20.1。
- 下一步：优先选择 MythicMobs 或 NeigeItems 夹具补 present/incompatible；若用户提供 BC 端插件基线，按 Lightfall/Waterfall bridge smoke 加共存验证。

## 2026-06-22 08:12 +08:00 - 1.20.1 Runtime selftest smoke PASS

- 当前阶段：继续补 `LmCore-v2` 1.20.1 Phase 2 能力矩阵，本轮聚焦 Runtime 六类服务的基础运行态链路。
- 本段重点：新增 `/lmcore runtime selftest <玩家>`；命令覆盖 `ExpressionService`、`RuleService`、`ActionService.validate`、`CostService.validate`、`RewardService.validate`、`ExecutionService.validate/execute` 与 unsupported execution 阻断。经济和奖励只走 validate，不调用 `charge/grant/execute` 扣款或发奖；唯一可见副作用是一条安全玩家 message。
- 验证记录：PowerShell parser 解析 diagnostics 脚本 `errorCount=0`；`mvn "-Dtest=LmCoreCommandTest,DefaultExpressionServiceTest,DefaultRuleAndActionServiceTest,DefaultCostAndRewardServiceTest,DefaultExecutionServiceTest" test` 通过 47 tests；`mvn test` 通过 137 tests；`mvn package -DskipTests` 通过；`git diff --check` 只有 LF/CRLF warning；dev-stack preflight 显示 Docker daemon、MySQL `127.0.0.1:3307`、Redis `127.0.0.1:6380` 均 open/healthy。
- 运行态记录：`scripts/Invoke-TestCellLmCoreDiagnostics.ps1 -CellId cell-06 -CellConfigPath F:/mcplugins/BlackBoxPro-dev-2.0/scripts/test-cells/cells-1201.json -SkipBuild -UseDevStackConfig -Json` 返回 `ok=true`、`details.runRuntimeSmoke=true`；命令链中 `/lmcore runtime selftest bot_player` 通过，断言 `Runtime selftest PASS`、`expression=true`、`rule=true`、`action.validate=true`、`cost.validate=true`、`reward.validate=true`、`execution.validate=true`、`execution.execute=true`、`unsupported-blocked=true` 和 `side-effects=message-only`。
- 收尾记录：同次 diagnostics 继续覆盖 PAPI present、Redis selftest、PlayerState selftest、config defaults、EconomyService、ItemService、ChatService、status/deps/schema；cleanup 为部署恢复、cell stop/release、诊断库删除和临时 MySQL client ini 删除均成功。复查 `cell-06` 未运行，端口 `25615/38130/38131` 无监听，`%TEMP%` 无 `lmcore-mysql-client-*.ini`。
- 遗留问题：该证据覆盖 Runtime 本体基础服务链路，不等于外部物品库 present/incompatible、Vault/PlayerPoints provider present 或 PlayerChat 插件 present 反射事件路径已完成；README 仍不改成正式支持 1.20.1。

## 2026-06-22 07:48 +08:00 - 1.20.1 PlayerState V2 selftest smoke PASS

- 当前阶段：继续补 `LmCore-v2` 1.20.1 Phase 2 能力矩阵，本轮聚焦 PlayerState V2 本体 save/flush/release 基础运行态证据。
- 本段重点：新增 `PlayerStateSelftestResult`、`PlayerStateSyncService.selftest(...)` 默认方法和 `/lmcore playerstate selftest <玩家|UUID> [timeoutMillis]`；`DefaultPlayerStateSyncService` 懒注册/复用内部 `LmCore/lmcore-selftest` handle，执行 `ensureLoaded -> setSnapshot -> save -> flush -> release`，直查 `lmcore_player_state_selftest` 临时 marker 并按 marker 清理。selftest 不调用 `releaseAll`，不会释放同玩家业务 handle。
- 验证记录：PowerShell parser 解析 diagnostics 脚本 `errorCount=0`；`mvn "-Dtest=LmCoreCommandTest,DefaultPlayerStateSyncServiceTest" test` 通过 70 tests；`mvn test` 通过 136 tests；`mvn package -DskipTests` 通过；`git diff --check` 只有 LF/CRLF warning；dev-stack preflight 显示 Docker daemon、MySQL `127.0.0.1:3307`、Redis `127.0.0.1:6380` 均 open/healthy。
- 运行态记录：`scripts/Invoke-TestCellLmCoreDiagnostics.ps1 -CellId cell-06 -CellConfigPath F:/mcplugins/BlackBoxPro-dev-2.0/scripts/test-cells/cells-1201.json -SkipBuild -UseDevStackConfig -Json` 返回 `ok=true`、`details.runPlayerStateSmoke=true`；命令链中 `/lmcore playerstate selftest bot_player` 通过，断言 `PlayerState selftest PASS`、`state-key=lmcore-selftest`、`ensure=READY`、`save=SUCCESS`、`flush=true`、`release=true`、`persisted=true`、`cleanup=true`。
- 收尾记录：同次 diagnostics 继续覆盖 PAPI present、Redis selftest、config defaults、EconomyService、ItemService、ChatService、status/deps/schema/runtime；cleanup 为部署恢复、cell stop/release、诊断库删除和临时 MySQL client ini 删除均成功。复查 `cell-06` 未运行，端口 `25615/38130/38131` 无监听，插件目录恢复为 `lm-core-1.1.0-SNAPSHOT.jar`、`PlaceholderAPI-2.11.6.jar`、`PlayerCurrency-1.3.0.jar`、`经济-Vault.jar`，`%TEMP%` 无 `lmcore-mysql-client-*.ini`。
- 遗留问题：该证据覆盖 PlayerState V2 本体诊断 handle 的基础 save/flush/release，不等于所有下游业务 handle 的 1.20.1 e2e 都已覆盖。README 仍不改成正式支持 1.20.1。

## 2026-06-22 07:25 +08:00 - 1.20.1 ChatService Bukkit fallback smoke PASS

- 当前阶段：继续补 `LmCore-v2` 1.20.1 Phase 2 能力矩阵，本轮聚焦 PlayerChat 缺失时的 Bukkit chat fallback。
- 本段重点：新增 `ChatSelftestResult`、`ChatService.selftestBukkitFallback(...)` 默认方法和 `/lmcore chat selftest <玩家> [message...]`；`DefaultChatService` 只临时注册 fallback listener 并触发 Bukkit `AsyncPlayerChatEvent` 探针，最后只注销该临时 listener，不改变现有 capture 注册。
- 验证记录：PowerShell parser 解析 diagnostics 脚本 `errorCount=0`；`mvn -Dtest=LmCoreCommandTest test` 通过 22 tests；`mvn test` 通过 132 tests；`mvn package -DskipTests` 通过；dev-stack preflight 显示 Docker daemon、MySQL `127.0.0.1:3307`、Redis `127.0.0.1:6380` 均 open。
- 运行态记录：`scripts/Invoke-TestCellLmCoreDiagnostics.ps1 -CellId cell-06 -CellConfigPath F:/mcplugins/BlackBoxPro-dev-2.0/scripts/test-cells/cells-1201.json -SkipBuild -UseDevStackConfig -Json` 返回 `ok=true`、`details.runChatSmoke=true`；命令链中 `/lmcore chat selftest bot_player lmcore-chat-fallback-diagnostics` 通过，断言 `Chat selftest PASS`、`PlayerChat=missing`、`bukkit-fallback=true`、`captured=true`、`type=PUBLIC` 和探针 message。
- 收尾记录：同次 diagnostics 继续覆盖 PAPI present、Redis selftest、config defaults、EconomyService、ItemService、status/deps/schema/runtime；cleanup 为部署恢复、cell stop/release、诊断库删除和临时 MySQL client ini 删除均成功。复查 `cell-06` 未运行，端口 `25615/38130/38131` 无监听，插件目录恢复为 `lm-core-1.1.0-SNAPSHOT.jar` 与 `PlaceholderAPI-2.11.6.jar`，`%TEMP%` 无 `lmcore-mysql-client-*.ini`。
- 遗留问题：该证据只覆盖 PlayerChat 缺失时的 Bukkit fallback；PlayerChat 插件 present 的 `PlayerChannelChatEvent` / `PlayerChannelTellEvent` 反射路径仍需后续插件 fixture。README 仍不改成正式支持 1.20.1。

## 2026-06-22 07:08 +08:00 - 1.20.1 EconomyService readonly smoke PASS

- 当前阶段：继续补 `LmCore-v2` 1.20.1 Phase 2 能力矩阵，本轮聚焦 EconomyService 在 Arclight 1.20.1 下的只读 provider 诊断。
- 本段重点：新增 `/lmcore economy selftest <玩家> [currency...]`，默认检查 `vault`、`player_points`、`player_currency:money`；命令只调用 `statusMessage`、`availableProviders`、`isAvailable`、`getBalance` 和 `has(0)`，不调用 `withdraw` / `deposit` / `set`。`Invoke-TestCellLmCoreDiagnostics.ps1` 新增 `-RunEconomySmoke`，`-UseDevStackConfig` 默认开启。
- 验证记录：`mvn -Dtest=LmCoreCommandTest test` 通过 21 tests；`mvn test` 通过 131 tests；`mvn package -DskipTests` 通过；dev-stack preflight 显示 Docker daemon、MySQL `127.0.0.1:3307`、Redis `127.0.0.1:6380` 均 open。
- 运行态记录：`scripts/Invoke-TestCellLmCoreDiagnostics.ps1 -CellId cell-06 -CellConfigPath F:/mcplugins/BlackBoxPro-dev-2.0/scripts/test-cells/cells-1201.json -SkipBuild -UseDevStackConfig -Json` 返回 `ok=true`、`details.runEconomySmoke=true`；命令链中 `/lmcore economy selftest bot_player vault player_points player_currency:money` 通过，断言 `Economy selftest PASS`，并确认 `player_currency:money` 为 `provider=player_currency` 且 `available=true`。
- 收尾记录：同次 diagnostics 继续覆盖 PAPI present、Redis selftest、config defaults、ItemService、status/deps/schema/runtime；cleanup 为部署恢复、cell stop/release、诊断库删除和临时 MySQL client ini 删除均成功。复查 `cell-06` 未运行，端口 `25615/38130/38131` 无监听，插件目录恢复为 `lm-core-1.1.0-SNAPSHOT.jar` 与 `PlaceholderAPI-2.11.6.jar`，`%TEMP%` 无 `lmcore-mysql-client-*.ini`。
- 遗留问题：Vault jar/API present 不等于注册 Economy provider；PlayerPoints 当前缺失或不可用。本轮只确认 Vault / PlayerPoints 有可诊断行，Vault Economy provider present 和 PlayerPoints provider present 仍需后续可用插件或 fixture。README 仍不改成正式支持 1.20.1。

## 2026-06-22 06:52 +08:00 - 1.20.1 ItemService native/missing smoke PASS

- 当前阶段：继续补 `LmCore-v2` 1.20.1 Phase 2 能力矩阵，本轮聚焦 ItemService 在无额外物品库插件的 Arclight 1.20.1 运行态证据。
- 本段重点：新增 `/lmcore item selftest <玩家> [material]`，只构建 Bukkit 原生物品、empty slot 和 player head，不写背包；新增 `/lmcore item resolve <玩家> <mm-|ni-表达式>`，只解析外部物品库表达式，不发放物品。`Invoke-TestCellLmCoreDiagnostics.ps1` 新增 `-RunItemServiceSmoke`，`-UseDevStackConfig` 默认开启。
- 验证记录：`mvn "-Dtest=LmCoreCommandTest,ItemLibraryExpressionParserTest" test` 通过 26 tests；`mvn test` 通过 130 tests；`mvn package -DskipTests` 通过；Windows PowerShell parser 解析 diagnostics 脚本 `errorCount=0`；dev-stack preflight 显示 Docker daemon、MySQL `127.0.0.1:3307`、Redis `127.0.0.1:6380` 均 open。
- 运行态记录：`scripts/Invoke-TestCellLmCoreDiagnostics.ps1 -CellId cell-06 -CellConfigPath F:/mcplugins/BlackBoxPro-dev-2.0/scripts/test-cells/cells-1201.json -SkipBuild -UseDevStackConfig -Json` 返回 `ok=true`、`details.runItemServiceSmoke=true`；命令链中 `/lmcore item selftest bot_player DIAMOND`、`/lmcore item resolve bot_player mm-lmcore_missing_probe*1`、`/lmcore item resolve bot_player ni-lmcore_missing_probe*1` 均通过，分别断言 `Item selftest PASS`、`MythicMobs plugin is missing or disabled`、`NeigeItems plugin is missing or disabled`。
- 收尾记录：同次 diagnostics 继续覆盖 PAPI present、Redis selftest、config defaults、status/deps/schema/runtime；cleanup 为部署恢复、cell stop/release、诊断库删除和临时 MySQL client ini 删除均成功。复查 `cell-06` 未运行，端口 `25615/38130/38131` 无监听，插件目录恢复为 `lm-core-1.1.0-SNAPSHOT.jar` 与 `PlaceholderAPI-2.11.6.jar`，`%TEMP%` 无 `lmcore-mysql-client-*.ini`。
- 遗留问题：ItemService 的 MythicMobs / NeigeItems dependency-present 和真实 API incompatible 路径仍需后续安装对应插件或构造测试夹具；Phase 2 还需补经济适配、PlayerChat fallback 和更多软依赖降级证据。README 仍不改成正式支持 1.20.1。
- 下一步：优先补 Vault / PlayerPoints / PlayerCurrency present/missing，或准备 MythicMobs / NeigeItems 1.20.1 可用插件夹具后补 present/incompatible 矩阵。

## 2026-06-22 06:29 +08:00 - 1.20.1 config defaults smoke PASS

- 当前阶段：继续补 `LmCore-v2` 1.20.1 Phase 2 能力矩阵，本轮聚焦旧 `config.yml` 自动补默认且不覆盖已有值。
- 本段重点：`Invoke-TestCellLmCoreDiagnostics.ps1` 新增 `-RunConfigDefaultsSmoke`，`-UseDevStackConfig` 默认开启；脚本在部署后启动前构造旧配置 fixture，保留 `ai.user-agent=codex-config-defaults-smoke` 并删除 `log-cleanup` 默认块。
- 验证记录：`mvn -Dtest=ConfigDefaultsSupportTest test` 通过 1 test；`mvn test` 通过 128 tests；`mvn package -DskipTests` 通过；Windows PowerShell 5.1 parser 解析 diagnostics 脚本 `errorCount=0`。`scripts/Invoke-TestCellLmCoreDiagnostics.ps1 -CellId cell-06 -CellConfigPath F:/mcplugins/BlackBoxPro-dev-2.0/scripts/test-cells/cells-1201.json -SkipBuild -UseDevStackConfig -Json` 返回 `ok=true`、`details.runConfigDefaultsSmoke=true`，`configDefaultsSmoke.startup.ok=true`、`afterReload.ok=true`；旧 `ai.user-agent` 保留，`log-cleanup.enabled=true`、`retention-days=15`、`interval-hours=24` 被补回。
- 收尾记录：同次 smoke 继续覆盖 PAPI present、Redis selftest、status/deps/schema/runtime；cleanup 为部署恢复、cell stop/release、诊断库删除和临时 MySQL client ini 删除均成功。复查 `cell-06` 端口 `25615/38130/38131` 无监听，lease `locked=false`，插件目录恢复为 `lm-core-1.1.0-SNAPSHOT.jar` 与 `PlaceholderAPI-2.11.6.jar`，`%TEMP%` 无 `lmcore-mysql-client-*.ini`。
- 遗留问题：Phase 2 仍需补 ItemService 的 Bukkit / MythicMobs / NeigeItems 路径、Vault / PlayerPoints / PlayerCurrency present/missing、PlayerChat fallback，以及软依赖缺失/API 不兼容 graceful degradation；README 仍不改成正式支持 1.20.1。
- 下一步：优先从 ItemService 或经济适配中选择一个低副作用矩阵项继续补运行态证据。

## 2026-06-22 06:07 +08:00 - 1.20.1 Redis pub/sub selftest PASS

- 当前阶段：继续补 `LmCore-v2` 1.20.1 Phase 2 能力矩阵，本轮聚焦 RedisEventService 真实订阅/发布往返。
- 本段重点：新增 `/lmcore redis selftest [topic]` 运维诊断命令，命令订阅临时 topic、发布唯一 eventId 的 `RedisEventEnvelope`，收到匹配 envelope 后报告 PASS；超时路径通过 scheduler `runLater` 判定，不在 Bukkit 主线程 sleep/block。
- 已完成：`LmCoreCommand` 注册 `redis` 子命令；`Invoke-TestCellLmCoreDiagnostics.ps1 -UseDevStackConfig` 会显式写入 dev-stack Redis `127.0.0.1:6380` 并自动运行 `lmcore redis selftest lmcore.selftest.diagnostics`，也可通过 `-RunRedisSelftest` 显式开启。
- 关键决策：本轮 Redis selftest 是 Bukkit 本体能力证据，不需要改 `waterfall-bridge` 或重复跑 Lightfall bridge smoke；bridge 侧既有 success/source-timeout 证据仍有效。
- 验证记录：`mvn "-Dtest=LmCoreCommandTest,RedisTopicRoutingRulesTest,DefaultRedisEventServiceTest" test` 通过 21 tests；`mvn test` 通过 128 tests；PowerShell AST 解析 `scripts/Invoke-TestCellLmCoreDiagnostics.ps1` 为 `errorCount=0`；`scripts/Invoke-TestCellLmCoreDiagnostics.ps1 -CellId cell-06 -CellConfigPath F:/mcplugins/BlackBoxPro-dev-2.0/scripts/test-cells/cells-1201.json -SkipBuild -UseDevStackConfig -Json` 返回 `ok=true`，命令链中 `/lmcore redis selftest lmcore.selftest.diagnostics` 断言命中 `Redis selftest PASS`、`topic=lmcore.selftest.diagnostics`、`received=true`。
- 遗留问题：Phase 2 仍需补 ItemService 的 Bukkit / MythicMobs / NeigeItems 路径、Vault / PlayerPoints / PlayerCurrency present/missing、PlayerChat fallback、配置补齐不覆盖旧值，以及软依赖缺失/API 不兼容 graceful degradation。
- 下一步：继续按 Phase 2 剩余矩阵补外部物品库、经济适配和聊天路径；README 暂不改成正式支持 1.20.1。

## 2026-06-22 05:43 +08:00 - 1.20.1 PlaceholderAPI present smoke PASS

- 当前阶段：继续补 `LmCore-v2` 1.20.1 Phase 2 能力矩阵，本轮聚焦 PlaceholderAPI expansion 注册与 runtime PAPI 解析的 dependency-present 路径。
- 本段重点：`plugin.yml` 当前是 `depend: [PlaceholderAPI]`，所以缺失路径判据是 LmCore 不加载，不是运行中 `Placeholder service: missing` 降级；本轮不改依赖类型，只补现有合同的 1.20.1 运行态证据。
- 已完成：扩展 `scripts/Invoke-TestCellLmCoreDiagnostics.ps1`，支持 `-UseDevStackConfig` 从 dev-stack `.env` 生成临时 MySQL client ini 访问 `3307`，并在 cleanup 删除；脚本部署前会快照并临时移除 `LmCore*.jar` / `lm-core*.jar` 变体，避免 1.20.1 cell 重复加载同名插件；diagnostics 命令链新增 `/lmcore runtime eval <玩家> {papi:%lmcore_server_id%}`。
- 验证记录：`scripts/Invoke-TestCellLmCoreDiagnostics.ps1 -CellId cell-06 -CellConfigPath F:/mcplugins/BlackBoxPro-dev-2.0/scripts/test-cells/cells-1201.json -SkipBuild -UseDevStackConfig -Json` 返回 `ok=true`；命令链中 `/lmcore runtime eval bot_player {papi:%lmcore_server_id%}` 断言命中 `original={papi:%lmcore_server_id%}` 与 `value=cell-06`，同时 `/lmcore status`、`/lmcore playerstate schema`、`/lmcore runtime eval bot_player {formula:100+20}`、`/lmcore deps` 均通过。
- 收尾记录：cleanup 为 `deploymentRestored=true`、`cellStopped=true`、`leaseReleased=true`、`diagnosticDatabaseDropped=true`、`tempMySqlClientConfigRemoved=true`；复查端口 `25615/38130/38131` 无监听，`cell-06` lease 为 `locked=false`，插件目录恢复为原 `lm-core-1.1.0-SNAPSHOT.jar` 与 `PlaceholderAPI-2.11.6.jar`，`%TEMP%` 无 `lmcore-mysql-client-*.ini` 残留。
- 补充验证：PowerShell AST 解析 `Invoke-TestCellLmCoreDiagnostics.ps1`、`Invoke-WaterfallBridgeSmoke.ps1`、`Test-WaterfallBridgeSmoke.ps1` 均为 `errorCount=0`；`scripts/Test-WaterfallBridgeSmoke.ps1` 通过。
- 遗留问题：Phase 2 仍需补 ItemService 的 Bukkit / MythicMobs / NeigeItems 路径、Vault / PlayerPoints / PlayerCurrency present/missing、PlayerChat fallback、Redis pub/sub 真实往返、配置补齐不覆盖旧值，以及软依赖缺失/API 不兼容 graceful degradation。
- 下一步：建议优先补 Redis pub/sub 自测命令或脚本，因为它不依赖额外软插件、不涉及玩家背包/扣款副作用，且 dev-stack Redis 已在 1.20.1 smoke 中 operational。

## 2026-06-22 05:05 +08:00 - Lightfall 1.20.1 modern 转服 smoke PASS

- 当前阶段：把 Lightfall 代理兼容从 1.12.2 后端链路推进到 `cell-06 -> cell-07` 的 1.20.1 modern 后端核心转服屏障路径。
- 本段重点：继续保持单 jar / 单 bridge artifact；1.20.1 服务端和 Lightfall 用 Java 17 运行，`LmCore.jar` 仍是 Java 8 bytecode。modern bot 通过 `-ModernBotExtraModJars F:/minecraft/test-cells/artifacts/lightfallclient-1.2.0.jar` 临时安装 Lightfall client mod，该测试资产不进仓库。
- 验证记录：`scripts/Invoke-WaterfallBridgeSmoke.ps1 -SkipBuild -UseTestCellBc -BackendProfile modern-1201 -BcConfigPath F:/mcplugins/BlackBoxPro-dev-2.0/scripts/test-cells/locks/cells-bc-lightfall-1201.json -UseDevStackConfig -ModernBotExtraModJars F:/minecraft/test-cells/artifacts/lightfallclient-1.2.0.jar -Scenario success -Json` 返回 `ok=true`、`observedState=transfer-succeeded`，代理日志出现 `ServerConnector [cell-06] has connected` 与 `ServerConnector [cell-07] has connected`。同参数 `-Scenario source-timeout` 返回 `ok=true`、`observedState=transfer-cancelled`，日志出现 `blocked transfer ... source server did not acknowledge`，阻断后没有 `cell-07` target 连接。复核修复后重新跑 fresh `success` 和 fresh `source-timeout`，两者仍为 `ok=true`。
- 修复记录：多智能体复核发现三个脚本边角风险并已收口：`ModernBotExtraModJars` 透传改为逗号列表归一化，避免多个 jar 触发 PowerShell 重复命名参数问题；bot extra mod restore 增加 bot 进程退出等待和恢复重试，结果写入 cleanup JSON；`Prepare-TestCellBcBackends.ps1` 把 `server.properties` 纳入 backend prepare/restore 快照，避免 modern smoke 污染端口、online-mode、secure profile 或 difficulty。
- 依赖记录：`lightfallclient-1.2.0.jar` SHA256 为 `7CF556DB222C5575AD6D4B614C9D2A8A214248A5F75D8891840C4500168ED90F`；未安装该客户端 mod 时 Lightfall 会拒绝 1.20.1 Forge handshake，提示需要安装 lightfall client mod，这不是 LmCore/bridge bug。
- 收尾记录：端口 `25615/38130/38131/25625/38140/38141/25645` 无监听，`cell-06/cell-07` lease 均 `locked=false`，匹配 `cmd/java/javaw` 进程为 0；临时 client mod、target `PlaceholderAPI-2.11.6.jar`、`TestCellBcBridgeHelper.jar`、`start-bc-backend-*.cmd`、`.codex-smoke-backup`、`Lightfall-1201-smoke.jar` 和临时 `cells-bc-lightfall-1201.json` 均不存在。
- 遗留问题：Lightfall modern 的 PlayerState transfer barrier success / timeout 已覆盖；完整 1.20.1 Phase 2 仍需补 PlaceholderAPI expansion、ItemService、经济适配、PlayerChat、Redis pub/sub 和软依赖缺失/不兼容路径。
- 下一步：不要把 README 改成正式支持 1.20.1；继续按 Phase 2 剩余能力矩阵补证据。

## 2026-06-22 04:05 +08:00 - Lightfall 真实代理 smoke PASS

- 当前阶段：在 1.20.1 / Lightfall 兼容线中补齐真实代理运行态证据。
- 本段重点：不用修改默认 `cells-bc.json`，通过临时 `-BcConfigPath` 把代理 jar 指向用户给的 `F:/360下载/lightfall (1).jar` 复制件，并用 Java 17 启动 Lightfall。
- 验证记录：静态检查确认 Lightfall `Main-Class=net.md_5.bungee.Bootstrap`，主类/API major 52，最低 Java 8+，当前 bridge 依赖的 Bungee/Waterfall API 与方法签名存在。`Invoke-TestCellBc.ps1 -Mode ensure` 使用 Java 17 启动 Lightfall 并监听 `127.0.0.1:25645`；`scripts/Invoke-WaterfallBridgeSmoke.ps1 -UseTestCellBc -SkipBuild -Scenario success -BcConfigPath <temp> -CellConfigPath cells.json -BotCellId cell-02 -DefaultBackendId cell-02 -TargetBackendId cell-03 -Json` 返回 `ok=true`、`observedState=transfer-succeeded`。代理日志包含 `Enabled lightfall`、`Loaded plugin LmCoreWaterfallBridge version 1.1.0`、`proxy=lightfall`，并出现 `ServerConnector [cell-02] has connected` 后 `ServerConnector [cell-03] has connected`。
- 修复记录：运行后发现 `Invoke-WaterfallBridgeSmoke.ps1` 部署快照旧实现用 UTF-8 文本读写 jar，会在 restore 时损坏二进制 jar；已改为 `ReadAllBytes/WriteAllBytes`，并给 `scripts/Test-WaterfallBridgeSmoke.ps1` 增加二进制快照回归测试。补跑 `scripts/Test-WaterfallBridgeSmoke.ps1` 通过，`mvn -f waterfall-bridge/pom.xml test` 通过 13 tests。
- 收尾记录：`cell-02/cell-03` lease 均为 `locked=false`，端口 `25645/25575/25585/38090/38091/38100/38101` 无监听，相关 `cmd/java/javaw` 进程无残留，临时 Lightfall jar/config 已删除。受旧脚本影响被写坏的 cell active jar 已用当前仓库构建产物重新复制，并通过 `jar tf` 验证可打开。
- 遗留问题：本次代理 smoke 使用 1.12.2 后端链路验证 Lightfall 代理兼容，不等于 `cell-06 -> cell-07` 这类 1.20.1 后端转服矩阵已完成。
- 下一步：补 1.20.1 后端 source/target 的 Lightfall 转服矩阵，尤其是 PlayerState transfer barrier success / timeout 和 1.20.1 bot 连接路径。

## 2026-06-22 03:40 +08:00 - 1.20.1 / Lightfall 迁移收尾复核

- 当前阶段：延续 2026-06-21 多智能体验收结果，做最终本地构建和知识库收口。
- 本段重点：确认 `lmcore:ps` 作为默认 plugin message channel 的双版本兼容依据，并确认 bridge 默认 package 不做错误部署复制。
- 验证记录：`mvn package -DskipTests` 通过并复制主插件到本地 Paper 插件目录；`mvn -f waterfall-bridge/pom.xml package -DskipTests` 通过且默认只产出 bridge jar。`javap` 复查 Spigot API 1.12.2 `StandardMessenger.validateChannel` 只检查非空和 `length <= 20`，当前 `lmcore:ps` 长度 9，且符合 1.13+ 命名空间格式。复核 Agent 发现的 diagnostics OP UUID 幂等问题和 Waterfall smoke YAML channel 误改风险已修复；补跑 PowerShell AST、`scripts/Test-WaterfallBridgeSmoke.ps1`、主工程 `mvn test`、bridge `mvn test` 和最终双 package 均通过。
- 后续更新：真实 Lightfall 代理 smoke 已在 04:05 记录中补齐；仍未完成的是 1.20.1 后端作为 source/target 的完整转服矩阵。

## 2026-06-21 22:49 +08:00 - 1.20.1 / Lightfall 本体与桥接多智能体验收 PASS

- 当前阶段：Bukkit 本体和 `waterfall-bridge` 已进入同一条 1.20.1 / Lightfall 兼容收口线。
- 本段重点：保持单 jar / 单 bridge artifact，不新增 Java 17-only API，不新增 Lightfall 专属编译依赖；bridge 默认构建不再复制到 Bukkit 插件目录。
- 已完成：本体侧集中 `RuntimeCompatibilityStatus`，`/lmcore status` 和 diagnostics 能显示 Java runtime、Java 8 bytecode、single-jar 策略、Bukkit legacy/modern 与 bridge readiness；bridge 侧新增 `ProxyRuntimeIdentity` 和 `/lmcorebridge status`，启动日志可见 proxy/runtime identity。
- 关键决策：`F:/360下载/lightfall (1).jar` 静态证据确认当前 Lightfall 仍提供 bridge 使用的 Bungee/Waterfall API，因此本轮继续兼容同一个 bridge artifact；本地部署 bridge 必须显式传 `"-Dbridge.deploy.dir=<proxy plugins dir>"`。
- 验证记录：`mvn "-Dtest=RuntimeCompatibilityStatusTest,LmCoreCommandTest" test` 通过 18 tests；`mvn test` 通过 125 tests；`mvn package -DskipTests` 通过；`mvn -f waterfall-bridge/pom.xml test` 通过 13 tests；`mvn -f waterfall-bridge/pom.xml package -DskipTests` 默认无部署复制；显式临时 `bridge.deploy.dir` 复制通过并清理；bridge smoke dry-run checklist 包含 `lmcorebridge status`；`git diff --check` 通过，仅 LF/CRLF warning。
- 遗留问题：真实 Lightfall 代理启动与 `/lmcorebridge send` 运行态 e2e 尚未执行；完整 1.20.1 Phase 2 能力矩阵仍未完成，README 仍不应宣称完整正式支持 1.20.1。
- 下一步：在受控 Lightfall/BC 测试环境部署 bridge，执行 `/lmcorebridge status`、`/lmcorebridge servers`、`/lmcorebridge send <player> <server>`，再补后端 `/lmcore status` bridge readiness 和 PlayerState transfer barrier 证据。

## 2026-06-21 21:35 +08:00 - 1.20.1 兼容基线与运行态 smoke PASS

- 当前阶段：`LmCore-v2` 1.20.1 / Arclight 先完成单 jar 兼容基线与基础命令 smoke。
- 本段重点：保持 Java 8 bytecode target，用 Java 17 运行 1.20.1 服务端；不拆 legacy / modern 两套产物。
- 已完成：新增运行兼容状态工具，`/lmcore status` 输出“运行兼容”分区，`/lmcore deps` 输出 `Runtime compatibility` 行；新增 `knowledge/13-compatibility-1.20.1-plan.md` 并同步知识库索引、当前关注点和构建验证说明。
- 关键决策：Java 17 运行时本身不是拆插件的理由；只有出现 Java 17-only API、1.20.1-only 编译期 API、依赖最低 Java 17、兼容层失控或下游生态实际分裂时，再评估 `lm-core-api` + legacy / modern 分体。
- 验证记录：`mvn -Dtest=RuntimeCompatibilityStatusTest,LmCoreCommandTest test` 通过 17 tests；`mvn test` 通过 124 tests；`mvn -f waterfall-bridge/pom.xml test` 通过 10 tests；`mvn package -DskipTests` 通过。`cell-06` / Arclight 1.20.1 smoke 通过 `/lmcore status`、`/lmcore deps`、`/lmcore testdb`、`/lmcore runtime eval bot_player {formula:100+20}`、`/lmcore reload`；启动证据包含 Java runtime `17.0.18`、bytecode target `Java 8`、`single-jar dual-version`、`modern=true`、DB / Redis operational、`LmSquad enabled`。
- 遗留问题：完整 Phase 2 能力矩阵还未覆盖 PlaceholderAPI、ItemService、软依赖 present/missing、PlayerState V2 transfer barrier 等路径；README 暂不升级为正式声明完整支持 1.20.1。
- 下一步：按 `knowledge/13-compatibility-1.20.1-plan.md` 继续补 1.20.1 Phase 2 矩阵；每次运行态 smoke 后必须 stop + release cell 并复查端口/lease/临时文件。

## 2026-05-06 12:50 +08:00 - P1/P2 多 agent 内部重构 PASS

- 当前阶段：`LmCore-v2` P/G/E 重构计划已完成，范围限定为内部结构拆分，不改变 public API、配置、plugin 描述、Waterfall bridge 或本地部署行为。
- 本段重点：按 `PlayerState -> Command -> Database` 顺序验收，主线程负责 contract、diff review 和最终 PASS/FAIL 裁决；worker 只处理各自 ownership。
- 已完成：PlayerState 拆出 `PlayerStateCoordinatorSchema`、`PlayerStateOperationQueue`、`PlayerStateSessionRepository`；Command 拆出 `LmCoreCommandContext`、`LmCoreSubCommand` 和子命令类，`LmCoreCommand` 保持单入口 router；Database 拆出 profile settings/state/loader/factory，`DefaultDatabaseService` 继续作为 synchronized registry facade。
- 关键决策：本轮不抽 `DefaultPlayerStateHandle`，避免扩大 dirty、transfer fail-closed 和 schema 去重语义风险；Economy provider 策略化与 Execution step handler 策略化继续作为后续专项。
- 验证记录：`cmd.exe /d /s /c "mvn test"` 通过 121 tests；`cmd.exe /d /s /c "mvn -f waterfall-bridge/pom.xml test"` 通过 10 tests；`git diff --check` 通过，仅有 Git CRLF 提示。
- 未覆盖：本轮按计划未运行 `mvn package`，没有复制 jar 到本地测试服，也未做 test-cell 运行态 smoke。
- 下一步：如继续优化，建议另开 Economy provider 策略化专项，再另开 Execution step handler 策略化专项；不要混入本轮已通过的 P1/P2 重构 diff。

## 2026-05-01 14:50 +08:00 - 第二批 ExecutionService 分支合并清理

- 当前阶段：`LmSkillView` 与 `LmPlayerTalent` 第二批 ExecutionService 下游反馈已完成主线合并与分支清理。
- 本段重点：先收口已通过运行态 smoke 的两个下游，不扩展 `LmCore-v2` 新能力。
- 已完成：`LmSkillView` 快进合并 `codex/lmcore-exec-feedback-lmskillview` 到 `main`，移除隔离 worktree 并删除分支；`LmPlayerTalent` 快进合并 `codex/lmcore-exec-feedback-lmplayertalent` 到 `main` 并删除分支。
- 关键决策：保留 `LmSkillView` 主工作树中既有未提交 `README.md` 改动，不 stage、不回滚；`LmPlayerTalent` 整条分支包含此前稳定性/回归入口改动，作为已验证分支整体快进到 `main`。
- 验证记录：合并前 `LmSkillView mvn test`、`mvn package -DskipTests` 通过，`LmPlayerTalent/taboolib-poc gradlew.bat test --rerun-tasks`、`build --rerun-tasks` 通过；合并后 `LmSkillView mvn test && mvn package -DskipTests` 通过，`LmPlayerTalent/taboolib-poc gradlew.bat build --rerun-tasks` 通过。
- 遗留问题：`Lmshop` Germ 点击仍未关闭；`LmQuestTracker` 真实 Chemdah 完成事件缺少稳定 fixture；`LmRandomDungeon` 与 `Lmwiki` 仍需先收口各自未提交主线改动。
- 下一步：优先处理 `Lmshop` Germ hit-test；若先做任务链路，则为 `LmQuestTracker` 准备 Chemdah completion fixture。

## 2026-05-01 11:45 +08:00 - 第二批 ExecutionService 下游运行态 smoke

- 当前阶段：第二批 `LmSkillView` 与 `LmPlayerTalent` 已从代码级接入推进到 `cell-01` 运行态 PASS；本轮仍不扩展 `LmCore-v2` 新能力。
- 本段重点：验证真实成功路径后的 `ExecutionService.validate(...) -> execute(...)`，并确认重复/失败路径不触发玩家反馈副作用。
- 已完成：`LmSkillView` 在隔离 worktree 的技能升级成功路径触发 `LMEXEC SKILL skill=codex_skill3 level=2`；重复升级返回“技能已达最高等级”且未再次触发反馈。`LmPlayerTalent/taboolib-poc` 在 GUI slot 13 放入 `DIAMOND_SWORD` 并点击 slot 15 后触发 `upgrade-success` 与 `LMEXEC TALENT button=upgrade item=DIAMOND_SWORD`；无输入失败路径无新反馈。
- 关键决策：`ExecutionService` v1 边界不变，只做玩家可见反馈；`LmRandomDungeon` 与 `Lmwiki` 因各自未提交主线改动仍延后，不混入本批运行态结论。
- 验证记录：本轮先构建 `LmCore-v2 mvn package -DskipTests`、`LmSkillView mvn package -DskipTests`、`LmPlayerTalent/taboolib-poc gradlew.bat build -x test`，随后在 `cell-01` 部署临时 jar/config 做 smoke。`cell-01` 已 stop + release，端口 `25570/38080/38081` 无监听，临时 jar/config/ops/playerdata 与临时禁用的 `LmRandomDungeon` jar 均已恢复。
- 遗留问题：`Lmshop` Germ 点击仍未关闭；`LmQuestTracker` 真实 Chemdah 完成事件缺少稳定 fixture；`LmSkillView` cell 内旧配置 YAML 解析问题只在测试中用临时最小配置绕过，未作为业务配置修复提交。
- 下一步：后续若继续下游扩展，先处理 `Lmshop` Germ hit-test 或准备 `LmQuestTracker` completion fixture，再评估 `LmRandomDungeon` / `Lmwiki` 的未提交主线改动是否已收口。

## 2026-05-01 09:25 +08:00 - 第二批 ExecutionService 下游并行接入

- 当前阶段：`ExecutionService` v1 继续只做玩家可见反馈；本轮按多智能体分批推进新的下游候选，不扩 LmCore 能力。
- 本段重点：并行评估 `LmSkillView`、`LmPlayerTalent`、`LmRandomDungeon`、`Lmwiki`，只允许真实成功路径调用 `validate(...) -> execute(...)`。
- 已完成：`LmSkillView` 在隔离 worktree `C:/Users/Administrator/.codex/worktrees/lmskillview-exec-feedback` 完成技能升级成功反馈代码级接入；`LmPlayerTalent/taboolib-poc` 在分支 `codex/lmcore-exec-feedback-lmplayertalent` 完成 GUI 按钮成功反馈代码级接入。
- 关键决策：`LmRandomDungeon` 与 `Lmwiki` 技术上适合后续接入，但当前各自有未提交主线改动，且会触碰相同入口文件，本批只保留方案并延后，避免混合两个工作流。
- 验证记录：`LmSkillView` 执行 `mvn test`、`mvn package -DskipTests`、`git diff --check`；`LmPlayerTalent/taboolib-poc` 执行 `gradlew.bat test --rerun-tasks`、`gradlew.bat build --rerun-tasks`、`git diff --check`。均为代码级验证，未跑 test-cell。
- 遗留问题：两个新接入插件尚未在安装 LmCore-v2 的 test-cell 中开启 `execution-feedback.enabled=true` 做玩家可见反馈 smoke；`LmRandomDungeon` 需先收口 Sprint 16，`Lmwiki` 需先收口 PlayerState V2 改动。
- 下一步：主线程复核两个实现 diff，按仓库提交；随后排 test-cell 逐个验证成功路径反馈与失败/预览路径无副作用。

## 2026-04-30 12:14 +08:00 - 首批 ExecutionService 下游运行态验收

- 当前阶段：`ExecutionService` v1 不扩能力，只验收已接入下游的真实玩家可见反馈链路。
- 本段重点：使用 `cell-01` 补齐 `Lmshop`、`LmVIP`、`LmBattlePass`、`LmQuestTracker`、`LMMasterLoot` 的 PASS / BLOCKED 证据，并确认 GUI/PAPI/预览/重复路径不触发副作用。
- 已完成：`Lmshop` 命令购买成功触发 `LMEXEC SHOP` 和 actionbar，PAPI token parse 不生成订单；`LmVIP` 充值和 daily 领奖触发反馈，重复订单/重复领取不触发二次反馈；`LmBattlePass` GUI 首次领奖触发 `LMEXEC BP`，重复领取不触发；`LMMasterLoot` GUI 单抽触发 `LMEXEC LOOT` 和 actionbar；`LmQuestTracker` validate/open/debug 只读路径未触发 `LMEXEC QUEST`。
- 关键决策：本轮不开放命令、OP、权限组、经验、自定义 action provider 或跨服传送；`Lmshop` Sprint 2 仍不能标 done，因为 Germ 坐标点击没有触发 `clickDos`。
- 验证记录：本轮沿用已通过的构建/单测基线，并在 `cell-01` 做运行态验收；服务端日志未发现 Execution validate/execute 异常。清理后 `cell-01` 已 stop + release，端口 `25570/38080/38081` 无监听，临时 jar/config/SQLite/OP/Germ 模板与测试 DB 标记已恢复或清理。
- 遗留问题：`Lmshop` Germ 页面能打开并截图，但 `click_screen_at` / `move_mouse + click_mouse` 未触发点击动作；`LmQuestTracker` 缺少可控 Chemdah 完成 fixture，真实完成事件反馈保持 `BLOCKED`；`LmBattlePass` 默认奖励命令里 `%player%` 未替换属于业务模板问题，需另行修。
- 下一步：优先增强或人工完成 Germ hit-test，再为 `LmQuestTracker` 准备任务完成 fixture；不要把缺证据项写成 PASS。

## 2026-04-30 09:45 +08:00 - Redis 事件总线 wildcard topic

- 当前阶段：`LmCore-v2` 事件总线保持轻量 pub/sub 边界，不升级为持久化消息队列或业务真相源。
- 本段重点：按新决策补齐 `RedisEventService` 的 topic 通配订阅，让 `player.*` 这类 namespace 聚合订阅真实可用。
- 已完成：`RedisTopicRoutingRules.matches(...)` 从仅精确相等扩展为无 `*` 时精确匹配、有 `*` 时大小写不敏感 glob 匹配；`DefaultRedisEventService.dispatch(...)` 从只查 envelope topic 精确 bucket 改为遍历所有订阅桶并按 routing rules 过滤。
- API 合同：`RedisEventService.subscribe(...)` Javadoc 明确 `player.*` 可收到 `player.login` / `player.server-change`；业务关键逻辑仍建议订阅精确 topic，wildcard 更适合日志、监控、缓存失效和玩家 namespace 聚合。
- 验证记录：先跑 `mvn "-Dtest=RedisTopicRoutingRulesTest,DefaultRedisEventServiceTest" test` 得到预期红测：`player.*` 不匹配且 dispatch 不投递 wildcard；实现后同一命令通过 3 tests，`mvn test` 通过 112 tests。
- 未覆盖：本轮只做单元级 dispatch 验证，未连接真实 Redis，也未跑 test-cell 跨服 pub/sub smoke。

## 2026-04-30 02:34 +08:00 - 公共服务 review hardening

- 当前阶段：`LmCore-v2` 本轮不扩 runtime 能力，按 review findings 收口公共服务的线程、连接池、schema 初始化、snapshot 合同和错误输出边界。
- 本段重点：修复 5 个已确认问题，不改 Redis 精确 topic 分发模型。
- `PlayerDirectoryService`：`listOnlinePlayers()` 在 Bukkit 主线程不再直接发 bridge socket connect/read；主线程优先返回有效 bridge cache，无缓存时返回本服 local fallback 并异步刷新。新增 `server.proxy-bridge.player-directory-cache-ttl-ms`，默认 `1000ms`；调度器异常不会让刷新标记永久卡住。
- `DefaultDatabaseService`：`ProfileSettings` 增加等价比较，`ProfileState` 保存 settings 副本；`reload()` 遇到未变且可用的 profile 直接复用旧连接池，避免无配置变化时 Hikari pool churn。
- `DefaultPlayerStateSyncService`：coordinator schema ready 从每个 handle 提升到 service 级 `coordinatorKey(database)` 缓存，同一数据库多个 handle 只跑一次协调表 DDL/schema 检查；`shutdown()` 会清空该缓存。
- `PlayerState` snapshot 合同：`PlayerStateHandle` / `PlayerStateStore` Javadoc 明确 LmCore 不 clone `T`，调用方应传不可变对象或防御性副本，store 不应保留或 mutate 引用。
- `DefaultAiService`：HTTP 4xx/5xx 异常不再携带完整响应体，body 统一折行并限制到 500 字符，避免 `/lmcore testai` 或业务日志泄漏完整上游错误上下文。
- 验证记录：`mvn "-Dtest=DefaultPlayerDirectoryServiceTest" test` 通过 3 tests；`mvn "-Dtest=DefaultPlayerDirectoryServiceTest,DefaultDatabaseServiceTest,DefaultAiServiceTest,DefaultPlayerStateSyncServiceTest" test` 通过 51 tests；`mvn test` 通过 110 tests。
- 未覆盖：本轮未部署 test-cell，也未做真实 Waterfall bridge socket 或真实 AI provider smoke；如要发测试服，需要另跑本地部署/运行态 smoke。

## 2026-04-29 23:30 +08:00 - 扩展首批 ExecutionService 下游接入

- 当前阶段：`ExecutionService` v1 继续保持安全玩家可见反馈边界，不新增命令、OP、权限组、经验、自定义动作 provider 或跨服传送。
- 本段重点：在 `Lmshop`、`LMMasterLoot` 之外，安排并复核 `LmVIP`、`LmBattlePass`、`LmQuestTracker` 三个优先插件接入。
- `LmVIP`：反射调用 LmCore `ExecutionService`，只在充值入账、VIP 等级变化、奖励领取成功、手动权益刷新成功后触发；本轮修复了默认 `config.yml` 中注释吞掉 YAML key 的问题，并确认构建通过。
- `LmBattlePass`：领奖记录保存成功后触发 `reward-claim`；本轮补上 `validate(...)` 先于 `execute(...)`，并在 TabooLib 描述里生成 `softdepend: LmCore`。
- `LmQuestTracker`：Chemdah `QuestEvents.Complete.Post` 后触发任务完成反馈；本轮修复 `enabled` 被注释吞掉的问题，让 `source` 配置实际参与 `ExecutionRequest`，并补齐 `validate(...) -> execute(...)` 顺序。
- `Lmshop` 复核补丁：购买反馈适配器补齐 `validate(...) -> execute(...)` 顺序，校验失败不会触发执行，也不回滚已成功订单。
- 验证记录：`LmVIP` 定向反馈测试、全量测试和 `build` 通过；`LmBattlePass` 定向反馈测试、全量测试和 `build` 通过，产物 `plugin.yml` 含 `softdepend: LmCore`；`LmQuestTracker` 定向测试 4 tests、全量 `mvn test` 41 tests、`mvn package -DskipTests` 均通过；`Lmshop` 定向测试 19 tests、全量 `mvn test` 55 tests、`mvn package -DskipTests` 均通过。
- 未覆盖：三者均未跑 test-cell/客户端真实反馈 smoke；本轮只确认代码级成功路径、构建与配置边界。

## 2026-04-29 22:49 +08:00 - 首批下游 ExecutionService 接入复核

- 当前阶段：`ExecutionService` v1 已完成首批下游代码级接入验证。
- 本段重点：给优先接入插件安排 worker 并做主线程复核；本轮不再扩大 `LmCore-v2` 的执行能力，不开放任意命令。
- `Lmshop`：购买反馈只在订单写成 `DELIVERY_DISPATCHED` 后执行，配置 `categoryShop.purchaseFeedback.enabled=false` 默认关闭；GUI/PAPI/token 渲染仍只读。
- `LMMasterLoot`：抽奖反馈只在真实发奖和中奖记录写入后执行；默认只开玩家 actionbar，稀有全员公告默认关闭。
- 自检记录：`LmCore-v2 mvn -Dtest=DefaultExecutionServiceTest test` 通过 9 tests，`mvn test` / `mvn package` 均通过 104 tests；`Lmshop` 定向测试 18 tests、全量 54 tests、package 通过；`LMMasterLoot` 定向测试 10 tests、全量 16 tests、package 通过。
- 修正记录：复核 `LMMasterLoot` 时修复一条 reward-pack 耗尽重试提示的乱码文本。
- 未覆盖：两个下游的真实 test-cell / 客户端反馈触发 smoke 尚未执行；`Lmshop` Sprint 2 真实 Germ 点击仍未关闭。

## 2026-04-29 22:17 +08:00 - ExecutionService 计划式 delay

- 当前阶段：`ExecutionService` 继续只扩安全玩家可见反馈动作，本轮把 `[delay]` 从 unsupported 改为计划式延后执行。
- 本段重点：`delay` 单位为毫秒，支持表达式渲染；`validate` 只校验不调度，`execute` 遇到 delay 后立即返回“计划已接受”，后续步骤通过 Bukkit 主线程 scheduler 继续执行。
- 已完成：`ExecutionStep` 新增 `DELAY` 与 `[delay]` 解析；`DefaultExecutionService` 注入 `SchedulerService` 和 owner plugin；`runtime.execution.max-delay-millis` 默认 `600000`；README、runtime 合同、执行模块文档、current-task 已同步。
- 关键决策：不使用 `Thread.sleep`，不把 delay 做成命令执行入口；原始 `ExecutionResult` 不伪装包含未来步骤结果，延迟后的失败走日志；调度器拒绝任务时返回明确失败结果，不向业务插件抛出 unchecked exception。
- 验证记录：`mvn "-Dtest=DefaultExecutionServiceTest" test` 通过 9 tests；`mvn test` 通过 104 tests；`mvn package` 通过 104 tests，并复制 `LmCore.jar` 到本地 Paper 插件目录。
- 遗留问题：仍未开放任意 console/op/command/chat/kick/stp、跨服传送、自定义动作 provider、权限组和经验奖励。
- 下一步：优先选择一个下游在真实成交、开奖或任务完成链路接 `ExecutionService`；如果需要命令/权限组/经验，另开显式 reward/action 合同和验收矩阵。

## 2026-04-29 21:58 +08:00 - ExecutionService 全员反馈别名

- 当前阶段：`ExecutionService` v1 继续只扩安全玩家可见反馈，不开放命令、OP、踢人、跨服或 delay。
- 本段重点：补齐 LegendCore 风格低风险 all 变体，让下游能复用全员消息、ActionBar 和 Title。
- 已完成：`[msgAll]` / `[messageAll]` 映射到在线玩家广播；`[actionAll]` / `[actionbarAll]` 遍历在线玩家发送 ActionBar；`[titleAll]` 遍历在线玩家发送 Title。
- 关键决策：`*All` 只遍历当前 Bukkit 在线玩家，不向控制台发消息，不做跨服广播；跨服传送或全服跨代理通知后续应走专门服务。
- 验证记录：`mvn "-Dtest=DefaultExecutionServiceTest" test` 通过 5 tests，新增覆盖 `msgAll/actionAll/titleAll` 在无 context player 时执行且渲染表达式；`mvn test` 和 `mvn package` 均通过 100 tests，package 已复制 `LmCore.jar` 到本地 Paper 插件目录。
- 遗留问题：尚未实现 `delay`、`stp/stpAll`、`kick/kickAll`、`op/opAll`、`command/console`；其中 `op/opAll` 和任意命令不建议作为默认能力。
- 下一步：如继续扩展，优先设计 `ExecutionPlanService` 的 scheduler delay 合同，或设计绑定 PlayerState transfer barrier 的 `TransferService`。

## 2026-04-29 21:40 +08:00 - Runtime ExecutionService 安全执行模块

- 当前阶段：`codex/lmcore-execution-module` 分支新增 LmCore runtime 第三阶段安全执行模块。
- 本段重点：不复刻 LegendCore 任意命令模型，只把玩家可见反馈动作做成显式、可校验、可追踪的公共服务。
- 已完成：新增 `ExecutionService`、`ExecutionRequest`、`ExecutionStep`、`ExecutionResult`、`ExecutionStepResult` 和 `DefaultExecutionService`；注册到 Bukkit Services 与 `LmCoreApi.execution()`；diagnostics、reload status、`config.yml` 默认项、README 和知识库已同步。
- 关键决策：v1 只支持 `message`、`broadcast`、`actionBar`、`title`、`sound`、`closeInventory`；`[console]`、`[command]`、`[op]`、`[chat]`、`[kick]`、`[stp]`、`[delay]` 解析后作为 unsupported，在 validate 阶段明确失败。
- 验证记录：`mvn "-Dtest=DefaultExecutionServiceTest" test` 通过 4 tests；`mvn test` 通过 99 tests；`mvn package` 通过 99 tests 并复制 `LmCore.jar` 到本地 Paper 插件目录。
- 遗留问题：尚未做 test-cell 运行态执行命令，因为当前没有暴露管理员执行入口；后续应由 Lmshop、LMMasterLoot、VIP、任务或通行证等下游插件在真实成交/领奖链路里验收。
- 下一步：优先评估哪个下游先接 `ExecutionService` 做成交/开奖反馈；命令、权限组、经验、delay 编排如要开放，需要另开合同和验收矩阵。

## 2026-04-29 16:50 +08:00 - Lmshop 支付矩阵通过，剩余 Germ 真实点击

- 当前阶段：`LmCore-v2` runtime 第三阶段仍保持设计合同状态；`Lmshop` Sprint 2 仍是 partial pass，不能标记为 done。
- 本段重点：使用 `cell-05` 绕过前一轮 `cell-02` action relay 超时后，补齐分类 PAPI 与支付矩阵运行态证据；不继续扩展 runtime 代码。
- 已完成：`cell-05` relay `query_player_state` / `chat_command` / `query_chat_history` 均通过；`/lmcore runtime eval zzzderk {formula:100+20}` 返回 `value=120`；分类 PAPI token parse 不产生订单或扣款。
- 关键决策：命令发货继续留在 `Lmshop` 本地 dispatcher，`LmCore-v2` runtime v1 不纳入任意控制台命令奖励；第三阶段仍只维护 `knowledge/11-runtime-extension-contract.md` 合同。
- 验证记录：Vault 实付生成 `#1 [DELIVERY_DISPATCHED] category / quantum_solar / vault 10` 且 `money` 余额 `100 -> 90`；`player_currency:gold` 实付生成 `#2 [DELIVERY_DISPATCHED] category / quantum_solar / player_currency:gold 5` 且 `gold` 余额 `100 -> 95`；PlayerPoints 为 `0` 时购买 slot2 返回“余额不足”且没有新增成功订单；重复 gold token 被拒且订单数量不变。
- 清理记录：`cell-05` 已 stop + release，端口 `25605/38120/38121` 无监听；临时 jar、`LmCore/config.yml`、`LmShopBridge` 数据目录、`PlayerCurrency` / `PlayerPoints` SQLite、`ops.json` 均已恢复；本轮本地 dev DB 订单 `#1/#2` 已删除，`lmshop_order` 与 `lmshop_limit_counter` 计数为 0。
- 遗留问题：真实 Germ 坐标点击仍未验收；示例发货命令内部成功仍不能由 `Bukkit.dispatchCommand` 证明，只能证明命令已派发。
- 下一步：优先做一次人工可视 Germ 点击验收，或增强 BlackBoxPro Germ hit-test 后重测；该证据补齐前不要把 `Lmshop` Sprint 2 写成 done。

## 2026-04-29 15:45 +08:00 - Runtime 第三阶段合同与 Lmshop QA 阻塞收口

- 当前阶段：`LmCore-v2` runtime 第三阶段先落设计合同，`Lmshop` Sprint 2 仍保持 partial pass。
- 本段重点：按“先关闭已接入链路，再扩 runtime 能力”执行，但不把未覆盖项写成 done。
- 已完成：新增 `knowledge/11-runtime-extension-contract.md`，明确自定义变量继续走 `ExpressionService.registerProvider(...)`，自定义动作必须是显式 action provider，且要求 `source / reason / traceId`；默认不开放任意控制台命令、JavaScript、`setBlock`、`dropItem`。
- Lmshop 复测尝试：`cell-02` 临时部署当前 `LmCore.jar` / `LmShopBridge.jar`，并临时准备 `PlayerCurrency`、OP 和测试商城配置；服务端能启动到 `LmCore runtime` 与 economy providers 可见，但 BlackBoxPro action relay 在 `query_player_state` 阶段超时，未进入 PAPI/payment 业务命令。
- relay 探针：随后用 `ensure -SkipRelayCheck` 做不改文件短探针，`chat_command` / `query_chat_history` 仍超时，说明本轮阻塞在 test-cell action 链路，不是已确认的 Lmshop 业务失败。
- 验证记录：`mvn test` 通过 95 tests；`mvn package` 通过 95 tests；`scripts/Invoke-TestCellLmCoreDiagnostics.ps1 -CellId cell-04 -SkipBuild -Json` 通过，`/lmcore runtime eval zzzderk {formula:100+20}` 返回 `value=120`，cleanup 显示 restore、stop、release 均成功。
- 清理记录：两轮 `cell-02` 都已 stop + release；第一轮已按备份恢复 jar、`PlayerCurrency` / `PlayerPoints` 数据、`ops.json` 和临时 Germ 文件；本轮 release 后曾确认端口 `25575/38090/38091` 均无监听。最终总复查时 `cell-02` 已被其他 owner 重新租用，`38090` 监听不属于本轮残留；`cell-04` 诊断 smoke 已 release，端口 `25595/38110/38111` 均无监听。
- 遗留问题：`Lmshop` 分类 PAPI token、Vault 实付、`player_currency:gold` 实付、PlayerPoints 余额不足和真实 Germ 点击仍未覆盖；下一步先修复或绕过 action relay，再继续支付矩阵。

## 2026-04-29 14:35 +08:00 - Runtime 近期重点归档与剩余项

- 当前阶段：`LmCore-v2` runtime 第一阶段已落地，第二阶段 `CostService` / `RewardService` 已进入 action-backed MVP，并已用 `Lmshop` 做首个下游成交扣款接入样本。
- 本段重点：表达式/规则保持只读；经济消耗和奖励通过显式服务执行；下游 GUI、PAPI、token 渲染不得触发扣款、发货或物品发放。
- 已完成：`ExpressionService` / `RuleService` / `ActionService` 已注册并接入 `/lmcore runtime eval`、status 和 diagnostics；`CostService` 支持 Vault / PlayerPoints / PlayerCurrency 消耗；`RewardService` 支持经济发放和 `ItemService` 外部物品库奖励；`Lmshop` 购买成交已迁移到 `CostService.charge(...)`。
- 关键决策：命令发货仍留在业务插件本地 dispatcher，不把任意控制台命令塞进 LmCore runtime v1；订单、销量、限购、购买 token 继续由业务数据库/业务服务负责，不迁入 PlayerState V2。
- 验证记录：`LmCore-v2 mvn test` 通过 95 tests，`mvn package` 通过并复制 `LmCore.jar`；test-cell runtime eval smoke 通过；`Lmshop mvn test` 通过 48 tests，智能商城 `player_points` 通过 `CostService` 成交并生成 `DELIVERY_DISPATCHED` 订单，重复 token 被拒。
- 遗留问题：命令奖励、权限组、经验奖励、自定义动作注册尚未开放；`Lmshop` 真实 Germ 坐标点击、分类 PAPI token 运行态复测、Vault 实付、`player_currency:<type>` 实付、PlayerPoints 余额不足失败和发货命令内部成功判定仍未关闭。
- 下一步：先决定 `Lmshop` Sprint 2 用人工 Germ 点击验收还是增强 BlackBoxPro Germ 点击能力；随后补 Vault / PlayerCurrency / 余额不足支付矩阵，再设计第三阶段扩展接口和动作注册边界。

## 2026-04-29 12:03 +08:00 - Runtime test-cell 诊断 smoke 通过

- 当前阶段：`codex/legendcore` 已合并到 `main`，runtime 公共底座进入真实 test-cell 诊断验证。
- 本段重点：`scripts/Invoke-TestCellLmCoreDiagnostics.ps1` 现在会在 `lmcore status`、`lmcore playerstate schema` 之外额外执行 `/lmcore runtime eval <玩家> {formula:100+20}`，验证命令入口和只读表达式计算。
- 已完成：诊断脚本会临时给 bot 玩家写入 `ops.json` 并通过 snapshot 恢复，避免管理员命令因权限不足被误判为 runtime 失败。
- 验证记录：`scripts/Invoke-TestCellLmCoreDiagnostics.ps1 -CellId cell-01 -SkipBuild -Json` 通过，`ok=true`；`lmcore runtime eval zzzderk {formula:100+20}` 命中 `original={formula:100+20}` 与 `value=120`。
- 收尾记录：`cell-01` 无租约，`25570/38080/38081` 无监听，`ops.json=[]` 已恢复；脚本 cleanup 显示 `deploymentRestored=true`、`cellStopped=true`、`leaseReleased=true`、`diagnosticDatabaseDropped=true`。
- 下一步：优先把 `Lmshop` 作为首个下游 runtime 接入样本，确保 GUI/预览只读、购买确认才调用 `ActionService.execute`。

## 2026-04-29 12:50 +08:00 - CostService / RewardService 首版接入

- 当前阶段：runtime 第二阶段从底层 `ActionService` 向业务语义 API 过渡。
- 本段重点：新增 `CostService` / `RewardService` 及 `CostRequest`、`CostStep`、`RewardRequest`、`RewardStep`，业务插件可用 `validate` 做无副作用预检，用 `charge` / `grant` 做显式执行。
- 已完成：`CostService` 支持 Vault / PlayerPoints / PlayerCurrency 消耗；`RewardService` 支持经济发放和 `ItemService` 外部物品库奖励；两者均要求 `source / reason / traceId`，并委托底层 `ActionService` 复用校验、trace reason、经济余额校验和 best-effort 退款逻辑。
- 接入记录：`LmCoreApi.costs()` / `LmCoreApi.rewards()` 已外放；`LmCorePlugin` 已注册 Bukkit service；diagnostics 和 reload status 会输出 runtime costs/rewards 状态。
- 未做范围：命令奖励、权限组、经验、`setBlock`、`dropItem`、任意 JavaScript 和自定义动作注册仍未开放。
- 验证记录：`mvn "-Dtest=DefaultCostAndRewardServiceTest" test` 通过 2 tests；`mvn "-Dtest=DefaultCostAndRewardServiceTest,DefaultRuleAndActionServiceTest,LmCoreCommandTest" test` 通过 18 tests；`mvn test` 通过 95 tests；`mvn package` 通过 95 tests 并复制 `LmCore.jar` 到本地 Paper 插件目录。

## 2026-04-28 19:55 +08:00 - ItemService 物品库兼容 MM/NI

- 当前阶段：`ItemService` 已新增统一外部物品库表达式入口，支持 MythicMobs `mm-` 与 NeigeItems `ni-` 的解析、生成和发放。
- 本段重点：新增公共 API DTO 与 `ItemService` Java 8 default 方法；内部以 `internal/item` 解析器和软适配器隔离 MythicMobs / NeigeItems，不把两者加入 Maven 硬依赖；`/lmcore item give <玩家> <表达式>` 作为管理员测试入口。
- 已完成：支持 `mm-<id>*数量`、`mm-<id>*{ri:min:max}`、`ni-<id>::原始参数*数量`；数量上限为 `2304`；`ni-` 参数原样传给 NeigeItems；`mm-` 带 `::` 参数会明确失败；背包放不下的剩余物品自然掉落并统计 dropped。
- 关键修正：cell-10 的 MythicMobs 4.11.1 中 `MythicItem.generateItemStack(int)` 返回 `AbstractItemStack`，适配器通过反射调用 `BukkitAdapter.adapt(...)` 转成 Bukkit `ItemStack`，失败时再回退 `ItemManager#getItemStack(id)`。
- 验证记录：`mvn test` 与 `mvn package` 通过；已部署到 `server-cell-10` 后启动到 BlackBoxPro `/status ready=true`，日志显示 `MythicMobs item API: visible`、`NeigeItems item API: visible`，停服无 `Error occurred while disabling LmCore`。
- 验证阻塞：未启动 Forge 客户端/在线玩家，因此尚未做真实背包发放 E2E。
- 下一步：启动 cell-10 客户端并确认玩家在线后，执行 `/lmcore item give zzzderk mm-SkeletonKingSword*2`、`/lmcore item give zzzderk mm-SkeletonKingSword*{ri:1:4}`；NI 先确认真实 item id，再测 `ni-<id>::{"key":"value"}*2`。

## 2026-04-28 19:22 +08:00 - Runtime 规则计算与显式动作边界

- 当前阶段：`LmCore-v2` 已新增下游插件共享 runtime，覆盖只读表达式、规则判断和显式动作执行。
- 本段重点：新增 `ExpressionService` / `RuleService` / `ActionService` 公共 API；表达式不允许产生副作用，真实扣款、发奖、发物品只能由业务插件显式调用 action。
- 已完成：内置 `formula`、`min/max`、`randomInt/randomDouble`、`weight`、`date/timestamp`、`papi`、`permission`、`balance`、`has`；`ExpressionResult` 保留外部调用的原始表达式；`ActionService.validate` 不变更状态，`execute` 支持经济/物品动作，并会按最终解析出的经济金额再次校验正数和余额，失败后做 best-effort 经济退款。
- 关键决策：第一版不做 JavaScript、不做任意命令执行、不把 `setBlock` / `dropItem` 放进表达式；后续如需要这类能力，应作为显式 action 类型单独扩展。
- 接入记录：`LmCorePlugin` 已注册 runtime 三个服务；`LmCoreServiceImpl` 已接入 reload/status/diagnostics；`/lmcore runtime eval <玩家> <表达式>` 是只读诊断入口。
- 验证记录：`mvn "-Dtest=DefaultExpressionServiceTest,DefaultRuleAndActionServiceTest,LmCoreCommandTest" test` 通过 21 tests；`mvn test` 通过 93 tests；`mvn package` 通过 93 tests 并复制 `LmCore.jar` 到本地 Paper 测试服插件目录。

## 2026-04-28 15:56 +08:00 - LmVIP 基础能力接入验证

- 当前阶段：`LmVIP` 已追加纳入 `LmCore-v2` 基础服务接入范围，但不进入 PlayerState V2。
- 本段重点：`LmVIP` 的 Gradle 编译依赖通过 `mavenLocal()` 消费 `cc.mcstory:lm-core:1.1.0-SNAPSHOT`，该坐标由 `F:/mcplugins/LmCore-v2 mvn clean install -DskipTests` 提供；运行时仍只要求插件名 `LmCore` 和 `LuckPerms`。
- 已完成：确认 `F:/mcplugins/LmVIP` 当前基线 `2579a54 改用本地 Maven 依赖 LmCore` 已移除旧 `F:/mcplugins/LmCore/target/...` 硬编码路径；`LmVIP` 继续使用 `DatabaseRegistryService.database("LmVIP")` 和自己的 `lmvip_*` 业务表。
- 关键决策：`LmVIP` 的 VIP 等级、充值流水、领取记录、API 查询缓存不迁入 PlayerState V2；本轮验收中 `registered-handles=0` 是预期结果。
- 验证记录：`LmCore-v2 mvn clean install -DskipTests` 通过；`LmVIP clean build --stacktrace` 通过；test-cell `cell-01` 临时部署 `LmCore-v2 + LuckPerms-Bukkit-5.4.145 + LmVIP` 后，`/lmcore status`、`/lmcore testdb LmVIP`、`/vipadmin season start codex-v2-resume-155012 CodexV2`、`/vipadmin points add zzzderk recharge 100 codex order-155012 smoke`、`/vipadmin info zzzderk` 均通过。
- 数据库证据：`lmvip_seasons=1`、`lmvip_transactions=1`、`zzzderk total_points=100, vip_level=1`。
- 收尾记录：已停止本轮 cell、释放 owner `codex-lmvip-v2-20260428-151941-22828`、删除临时 `LmVIP.jar/LuckPerms.jar`、恢复 `ops.json=[]`、删除 `lmvip_%` 表；`cell-01` 随后被其他 owner 租用，本轮不再触碰。
- 下一步：基础能力清单里剩余重点转向 `LmSquad` 等未在本轮跑过完整 smoke 的插件；PlayerState V2 仍只按玩家个人 snapshot 需求单独评估。

## 2026-04-28 14:04 +08:00 - LmCore-v2 基础能力优先接入收口

- 当前阶段：六个相关插件的 `LmCore-v2` 基础服务接入已完成构建与本地运行态复核，PlayerState V2 接入继续保持后续专项。
- 本段重点：按 `LmAiSupport -> LmAuditWatch -> LmPlayerTalent -> Lmshop -> LmWeChat -> xchat` 顺序对齐依赖来源、旧 `F:/mcplugins/LmCore` 路径和测试部署基线；不新增业务命令、配置语义、数据库 schema 或 `PlayerStateHandle`。
- 已完成：`LmCore-v2` 已重新安装本地 Maven `cc.mcstory:lm-core:1.1.0-SNAPSHOT`；`LmWeChat`、`xchat` 的 systemPath 已切到 `LmCore-v2/target/lm-core-1.1.0-SNAPSHOT.jar`；`LmPlayerTalent/taboolib-poc` 明确保持 `PlayerCurrency-only` 且不引入 `LmCore`；相关 README/knowledge/current-task 已同步基础能力与 PlayerState 边界。
- 关键决策：本轮只做 `LmCore-v2` 基础服务对齐，不把“有数据库”的业务插件自动迁入 PlayerState。审计流水、订单/销量/限购、聊天/好友/通知、Redis presence、玩家目录展示和购买 token 继续保留在业务 DB、Redis 或现有基础服务边界。
- 验证记录：`LmCore-v2 mvn clean install -DskipTests` 与 `mvn package` 通过；`LmAiSupport mvn test/package` 通过；`LmAuditWatch mvn test/package` 通过；`LmPlayerTalent/taboolib-poc .\gradlew.bat test/build` 通过且无 `LmCore|Vault|PlayerPoints` 命中；`Lmshop mvn test` 与 `mvn package -DskipTests` 通过；`LmWeChat` pytest 35、Maven 126、package 和 BlackBox `smoke/persistence/redis/two-player` 均通过；`xchat mvn compile/package` 通过并完成 test-cell `/xchat`、`/xchat all`、`/xchat local`、`/wechat profile <uuid>` smoke。
- 遗留问题：`LmAiSupport / LmAuditWatch / Lmshop` 的本轮真实玩家命令 smoke 未重新单独跑，只做了构建和文档/依赖基线复核；`xchat` 的 Germ 组件级探针 `query_germ_screen` 当前 cell runtime 不支持，只用 `query_screen_state` 与截图确认界面打开。
- 下一步：如果继续基础服务统一，优先补各插件 test-cell 命令 smoke 的可复用脚本；如果继续 PlayerState V2，仍按玩家个人 snapshot 需求筛选，不从“需要数据库”这个条件倒推接入。

## 2026-04-28 13:20 +08:00 - 六个数据库插件 PlayerState V2 边界复核

- 当前阶段：继续收口 PlayerState V2 下游接入边界，避免把所有有数据库需求的插件都误迁入玩家态 snapshot。
- 本段重点：按用户指定顺序复核 `LmAiSupport`、`LmAuditWatch`、`LmPlayerTalent`、`Lmshop`、`LmWeChat`、`xchat`，区分 `LmCore DatabaseService` / Redis / PlayerDirectory 等基础能力接入与 PlayerState V2 接入。
- 已完成：在 `knowledge/09-player-state-integration-contract.md` 补充“不适合接入 PlayerState V2 的场景”；在 `knowledge/02-dev-rules.md` 写入“新玩家状态同步优先 V2，不再新增 V1”的稳定规则。
- 关键决策：数据库插件不等于 PlayerState 插件。PlayerState V2 只接“玩家个人可变状态 + 跨服会话一致性”；审计流水、订单/限购、聊天/好友、知识库、购买 token、presence 投影和目录展示状态继续由业务数据库、Redis 事件或现有 LmCore 基础服务承担。
- 顺序复核结论：`LmAiSupport` 是知识库/未回答问题/日志，`LmAuditWatch` 是审计流水，`LmPlayerTalent` 主要是物品天赋 GUI 与支付，`Lmshop` 是订单/销量/限购/token，`LmWeChat` 已用 MySQL 真相源 + Redis 即时同步，`xchat` 是无状态玩家目录；本轮均不进入 PlayerState V2 代码接入。
- 下一步：如继续筛选 V2 候选，优先找任务进度、等级、解锁、统计值这类玩家个人 snapshot 插件；如目标是统一数据库连接，则另开 `LmCore DatabaseService` 迁移/验收专项，不和 PlayerState V2 混在一起。

## 2026-04-28 12:50 +08:00 - LMMasterLoot 双服 claimed 并发通过

- 当前阶段：PlayerState V2 多服专项已补上 `LMMasterLoot` 两后端 / 两玩家近同时 claimed 并发样本。
- 本段重点：修复 `DefaultPlayerStateSyncService` 保存中再次 `setSnapshot()` 时 dirty 被旧保存清掉的问题；业务侧修复 reward-pack 占位项在 pack 耗尽后仍被当成真实奖励发放的问题。
- 已完成：`DefaultPlayerStateSyncService.saveNow()` / `prepareTransferNow()` 改为提交后按 `entry.snapshot != snapshot` 判断 dirty；`LMMasterLoot` concurrent hook 改为 target 直连 mod HTTP 与 UUID 诊断；`LootManager` 跳过耗尽 pack 占位项。
- 关键决策：不改 `LmCore-v2` public API；`claimed` 继续作为业务插件的独立原子占位，不进入 PlayerState。
- 验证记录：`LmCore-v2 mvn -Dtest=DefaultPlayerStateSyncServiceTest test` 通过 43 tests；`LmCore-v2 mvn package -DskipTests` 通过；`LMMasterLoot mvn test` 通过 12 tests；`LMMasterLoot` concurrent BC smoke 输出 `ok=true`，DB 证据为 `draw_sum=1`、`claimed_count=1`、`win_records_summary=1`。
- 收尾复查：`cell-02/cell-03` 无租约；端口 `25645/25575/38090/38091/25585/38100/38101` 无监听；测试玩家 `lmml_player_state` 残留为 0，`lmloot_bctest_claimed_records` / `lmloot_bctest_win_records` 临时表不存在。
- 遗留问题：还未做多轮 / 更多玩家 claimed 压测；跨服 GUI 剩余数量刷新仍未专项验证；`SkinWardrobe` PlayerJoin 自动 ensure 与慢速 release smoke 取舍仍待定。
- 下一步：评估是否把多 handle / business BC smoke 纳入慢速 release 阶段；如继续并发专项，补多轮 claimed 压测和失败注入。

## 2026-04-28 11:16 +08:00 - PlayerState V2 多 handle BC 专项通过

- 当前阶段：同一玩家、同一 source/target 中两个业务 handle 并存的 PlayerState V2 BC smoke 已通过，覆盖 `LMMasterLoot` 与 `SkinWardrobe` 同场景互不干扰。
- 本段重点：新增 `scripts/Invoke-PlayerStateV2MultiHandleBcSmoke.ps1` 与 `scripts/Invoke-PlayerStateV2MultiHandleBcHook.ps1`，继续复用 BlackBoxPro BC/test-cell 基础设施，不改 `LmCore-v2` public API，不迁 Gradle。
- 已完成：`cell-02 -> cell-03` 中 `zzzderk` 同时写入 `LmSkinWardrobe/skin-wardrobe-player-data` 和 `LMMasterLoot/masterloot-player-state`；source/target 均验证 `registered-handles=2, ready=2` 与两个 handle `local=READY, dirty=false`；transfer history 同时包含两个 plugin/state key 且 `state=COMMITTED`。
- 关键决策：多 handle smoke 仅在临时 test-cell 配置中把 source/target 与 Waterfall bridge 的 transfer barrier 超时提高到 `30000ms`，仓库默认配置不变；`SkinWardrobe` target 侧当前需要先用 `/sw debug` 触发业务加载，再做 READY 断言。
- 验证记录：`LmCore-v2 mvn package` 通过 70 tests；`waterfall-bridge mvn package` 通过 10 tests；`SkinWardrobe mvn package -DskipTests` 通过；`LMMasterLoot mvn package` 通过 10 tests；`Invoke-PlayerStateV2MultiHandleBcSmoke.ps1 -BotCellId cell-02 -SourceBackendId cell-02 -TargetBackendId cell-03 -SkipBuild -Json` 输出 `ok=true`。
- 收尾复查：`cell-02/cell-03` 无租约；端口 `25645/25575/38090/38091/25585/38100/38101` 无监听；相关 `.codex-smoke-backup`、`TestCellBcBridgeHelper.jar`、`start-bc-backend-*.cmd` 不存在；测试玩家 `lmsw_player_*`、`lmml_player_state`、`lmloot_bctest_*`、`lmcore_player_state_*` 行计数均为 0 或临时表已不存在。
- 遗留问题：`LMMasterLoot` 尚未做两个后端近同时点击的真实 claimed 并发压测；`SkinWardrobe` 是否需要 PlayerJoin 自动 ensure 仍需回到业务仓库评估；多 handle smoke 是否纳入 release smoke 慢速可选阶段尚未定。
- 下一步：优先做 `LMMasterLoot` 双服 claimed 并发专项；并把多 handle BC smoke 作为慢速 release smoke 候选项评估。

## 2026-04-28 10:27 +08:00 - PlayerState V2 多服业务矩阵扩展到 LMMasterLoot 与 SkinWardrobe

- 当前阶段：PlayerState V2 多服专项已从 `LmWiki` 扩展到 `LMMasterLoot` claimed/抽奖状态与 `SkinWardrobe` 装备状态恢复。
- 本段重点：继续 Maven，不改 `LmCore-v2` public API；所有业务多服 smoke 继续复用 BlackBoxPro BC/test-cell hook 机制，BC/Forge 连接使用 `localhost:25645`，不手写平行启动系统。
- 已完成：`LMMasterLoot` 多服 smoke 通过 `cell-04 -> cell-03`，source 抽中 `BC_LIMITED_REWARD`，target 可见 `draw_count=1`，二次尝试后 `claimed_count=1`；`SkinWardrobe` 多服 smoke 通过 `cell-04 -> cell-03`，source 执行 `/sw give` 与 `/sw selectvariant ... black`，target `/sw debug`、PlayerState READY 和 transfer committed 均通过。
- 关键决策：hook 输出必须瘦身并保持 ASCII 摘要；`SkinWardrobe` 的中文断言值只在 hook 内部运行，不写入跨脚本 JSON，SQL 证据用 `HEX(category_id)=E5B8BDE5AD90` 避免 MySQL CLI 编码差异。
- 验证记录：`LmCore-v2 mvn package` 通过 70 tests；`waterfall-bridge mvn package` 通过 10 tests；`SkinWardrobe mvn package -DskipTests` 通过；`Invoke-PlayerStateV2SkinWardrobeBcSmoke.ps1 -BotCellId cell-04 -SourceBackendId cell-04 -TargetBackendId cell-03 -SkipBuild -Json` 输出 `ok=true`、`bcSmoke.ok=true`、`databaseEvidence.ok=true`。
- 收尾复查：`cell-03/cell-04` 无租约；端口 `25645/25595/38110/38111/25585/38100/38101` 无监听；`.codex-smoke-backup`、`TestCellBcBridgeHelper.jar`、`start-bc-backend-*.cmd` 均不存在；测试玩家 `lmsw_player_*` 与 `lmcore_player_state_*` 行计数均为 0。
- 遗留问题：`LMMasterLoot` 仍未做双服同时点击 claimed 并发压测；`SkinWardrobe` 仍未覆盖 Germ GUI 跨服打开后的截图与变体按钮 hit-test；多 handle 同服并存和失败注入仍是后续专项。
- 下一步：选择多 handle 同服专项，或把业务 BC smoke 设计为 release smoke 的可选慢速阶段；另行观察 `DefaultPlayerStateSyncServiceTest.releaseAllTimeoutDoesNotDeleteSessionAfterBlockedDeleteCompletes` 的偶发时序失败。

## 2026-04-28 04:25 +08:00 - PlayerState V2 多服专项首条业务链路通过

- 当前阶段：`LmWiki` 已作为 PlayerState V2 首个真实业务多服 e2e 样本跑通 `cell-02 -> cell-03`。
- 本段重点：新增 `Invoke-PlayerStateV2LmWikiBcSmoke.ps1` / `Invoke-PlayerStateV2LmWikiBcHook.ps1`，复用 BlackBoxPro BC test-cell 启停与租约；给 `Run-TestCellBcSmoke.ps1` 增加 before/after transfer hook、外部 prepare/restore 复用和 helper jar 清理等待/重试。
- 已完成：源服 `cell-02` 上 `zzzderk` 触发 `diamond_sword` pickup，`/lmwiki progress` 从 `0/1` 到 `1/1`；经 `lmcorebridge send cell-03` 转服后，目标服 `cell-03` 的 `/lmwiki progress zzzderk diamond_sword` 仍为 `1/1`，`/lmcore playerstate status zzzderk` 为 `LmWiki/lmwiki-player-state local=READY, dirty=false`。
- 关键决策：本轮继续 Maven，不迁 Gradle，不改 `LmCore-v2` public API；多服 smoke 使用临时 ASCII `fail-message`，避免 1.12.2/CatServer 读取临时 YAML 时被中文双引号标量触发解析错误；部署时清理所有 `LmCore*.jar` / `lm-core*.jar` 变体，避免同名插件冲突。
- 验证记录：`LmCore-v2 mvn package` 通过 70 tests；`waterfall-bridge mvn package` 通过 10 tests；`LmWiki mvn package` 通过 10 tests；`scripts/Invoke-PlayerStateV2LmWikiBcSmoke.ps1 -SkipBuild -Json` 输出 `ok=true`；transfer intent 断言包含 `source=cell-02,target=cell-03,state=COMMITTED`。
- 遗留问题：多 handle 真实运行时、`LMMasterLoot` claimed/抽奖跨服并发、`SkinWardrobe` 装备状态跨服恢复、YAML legacy 迁移真实场景仍未覆盖。
- 下一步：继续扩展多服专项矩阵，优先做 `LMMasterLoot` claimed/抽奖状态或 `SkinWardrobe` 装备状态；再决定是否把业务 BC smoke 作为 release smoke 的可选慢速阶段。

## 2026-04-28 03:41 +08:00 - LmWiki 第四试点归档

- 当前阶段：`LmWiki` 已通过真实 test-cell smoke，归档为 `LmCore-v2` PlayerState V2 第四个完整业务试点。
- 本段重点：不改 `LmCore-v2` public API，不迁 Gradle；在 `Lmwiki` smoke 中补齐 `/lmcore status` 和 `/lmcore playerstate status zzzderk` 诊断断言，并补恢复后临时备份目录清理。
- 已完成：`Lmwiki` 单服真实玩家路径覆盖 `/lmwiki` 主菜单、成就总览、`item_collect` 解锁、`/lmwiki progress`、LmCore handle READY 诊断和玩家态 dirty=false 诊断。
- 关键决策：`Lmwiki` YAML 继续作为 DB 无记录时的一次性 legacy 来源；本轮不把 BlackBoxPro 通用 `Invoke-TestCell.ps1 ensure` 脏改视为已完成基础设施修复。
- 验证记录：`F:/mcplugins/Lmwiki/scripts/run-blackboxpro-smoke.ps1 -CellId cell-03 -SkipBuild` 输出 `ok=true, passed=4, failed=0`；`registered-handles=1, ready=1`；`LmWiki/lmwiki-player-state local=READY, dirty=false`；cleanup 四项均为 true；复查 `cell-03` 无租约、端口无监听、测试玩家四张 LmWiki 表计数为 0、`.codex-smoke-backup` 不存在。
- 遗留问题：真实跨服 transfer / READY 恢复 e2e、YAML legacy 迁移真实场景、BlackBoxPro 通用 ensure 稳定性仍未收口。
- 下一步：选择第五个低风险插件试点，或优先进入 PlayerState V2 多服专项。

## 2026-04-28 02:31 +08:00 - LmWiki 第四试点代码完成，真实 smoke 阻塞

- 当前阶段：`LmWiki` 已完成 `LmCore-v2` PlayerState V2 代码接入，但真实玩家 test-cell smoke 尚未通过，不能归档为第四完整试点。
- 本段重点：保持 Maven，不改 `LmCore-v2` public API；`LmWiki` 新增 `lmwiki-player-state` handle、JDBC snapshot store、READY 门闸、YAML legacy 一次性迁移，并增强 smoke 脚本的 LmCore 临时部署与清理能力。
- 已完成：`F:/mcplugins/Lmwiki` 的 `mvn test` 通过 10 tests，`mvn package` 通过；`F:/mcplugins/LmCore-v2` 的 `mvn package` 通过 70 tests；test-cell 曾启动到 `LmCore` 数据库 available、Redis operational、`LmWiki v1.0.0-SNAPSHOT` enabled、`zzzderk` 上线。
- 关键决策：玩家态未 READY 时 fail-closed，不返回默认空状态继续写业务；YAML 只作为 DB 无记录时的一次性 legacy 来源；当前阻塞先按 test-cell/BlackBoxPro relay 问题处理，不回退 `LmWiki` 接入设计。
- 验证记录：前两次 `cell-01` / `cell-02` 尝试已 stop/release/restore，无 cell 租约残留，无相关端口监听，测试玩家 LmWiki DB 行计数为 0。
- 遗留问题：BlackBoxPro 1.12.2 relay action 长时间不返回，导致 `/lmcore status`、`/lmcore playerstate status zzzderk`、`/lmwiki` GUI、`unlock/progress` 和 `item_collect` 链路尚未完成真实 smoke。
- 下一步：优先定位 relay `query_player_state` / action timeout 根因，或给 `Lmwiki` smoke 增加绕过该前置检查的启动路径；重跑 `F:/mcplugins/Lmwiki/scripts/run-blackboxpro-smoke.ps1 -SkipBuild`，通过后再把 `LmWiki` 归档为第四试点。

## 2026-04-28 00:58 +08:00 - SkinWardrobe 第三试点 smoke 收口

- 当前阶段：`SkinWardrobe` 已作为 `LmCore-v2` 第三个业务插件验收试点完成单服真实 smoke。
- 本段重点：不改 `LmCore-v2` public API，不迁工具链；只临时部署 `LmCore-v2` 与 `LmSkinWardrobe` 到 `cell-05`，客户端 JEI/Forge 版本不匹配时仅临时禁用 JEI 并在收尾恢复。
- 已完成：`SkinWardrobe mvn package -DskipTests` 成功；服务端启用后 `database(LmSkinWardrobe): available`；relay 正常；`/lmcore status` 显示 `registered-handles=1, ready=1`；`/sw give`、`/sw selectvariant ... black`、`/sw debug` 验证装备与变体；`/sw open` 后 Germ GUI 探针与截图确认黑色变体预览可见。
- 关键决策：本轮把 SkinWardrobe 定位为“已接入后的验收试点”，不是新迁移；Germ 变体按钮直接点击的自动化命中问题不在本轮强行修，后续归入 BlackBoxPro/Germ hit-test 专项。
- 验证记录：`/lmcore playerstate status zzzderk` 返回 `LmSkinWardrobe/skin-wardrobe-player-data local=READY, dirty=false`；SQL `skinwardrobe.lmsw_player_equipped` 返回 `category_id=帽子, skin_id=test_hat_20260101_variant, variant_id=black`；截图 `G:/MC/game/BlackBoxProTestCells/cell-05/.minecraft/versions/bot/screenshots/blackboxpro/zzzderk/skinwardrobe_v2_acceptance_20260428/001_after_open_black_variant.png`；收尾已 stop/release `cell-05`、恢复原始 jar 与 JEI、端口无监听、MariaDB-MC 已停止。
- 遗留问题：SkinWardrobe 真实跨服切换未覆盖；Germ 变体按钮自动点击坐标仍不稳定；`WardrobeGuiManager` DEBUG 日志发版前建议降噪或加开关。
- 下一步：继续选择下一个低风险业务插件做 V2 接入/验收；如回到 SkinWardrobe，先补 Germ 组件坐标/hit-test，再做双服/BC 状态恢复专项。

## 2026-04-28 00:08 +08:00 - LMMasterLoot 第二试点收口

- 当前阶段：`LMMasterLoot` 已从玩家态 READY / 基础命令验证推进到真实抽奖、发奖、PAPI 与数据库失败边界均通过，成为 `LmCore-v2` 第二个完整业务试点。
- 本段重点：只改 test-cell 临时 `plugins/LMMasterLoot/lootboxes/test.yml` 把 `test` 奖池费用设为 0，不改仓库默认配置；保持 Maven，不迁 Gradle，不改 `LmCore-v2` public API。
- 已完成：补 `ClaimedRewardStoreTest` 并发 `tryClaim` 不超发、`LMMasterLootExpansionTest` 覆盖 `global_latest` / `player_latest`；修复奖池列表 GUI 循环、GUI 点击识别兼容和 MySQL driver legacy fallback；真实玩家 `zzzderk` 跑通单抽、五抽、十连、手动次数奖励、保底奖励与背包溢出掉落。
- 关键决策：`win_records` 本阶段继续保持 audit/display-only；`claimed` 并发以 JDBC 单测为主，真实跨服并发放到后续多服专项。
- 验证记录：`LmCore-v2 mvn package` 通过 70 tests；`scripts/Invoke-PlayerStateV2ReleaseSmoke.ps1 -SkipBuild -Json` 输出 `ok=true` 且 cleanup 全 true；`LMMasterLoot mvn test` / `mvn package` 均通过 10 tests；test-cell 显示 `LMMasterLoot enabled`、PAPI expansion registered、`registered-handles=1, ready=1`，各抽奖/发奖路径后 `LMMasterLoot/masterloot-player-state local=READY, dirty=false`，PAPI 两个 latest 变量返回格式化中奖记录，MySQL 不可连接时 fail-fast disable。
- 遗留问题：真实多服 claimed 并发、跨服 GUI 剩余数量刷新、`win_records` 是否升级为可回填真源仍未纳入本阶段。
- 下一步：选择下一个低风险业务插件接入 V2；另开 LMMasterLoot 多服 claimed 展示刷新专项时，从 JDBC 并发测试和 test-cell 双服 smoke 开始。

## 2026-04-27 20:58 +08:00 - Release smoke 修复与 LMMasterLoot 第二试点

- 当前阶段：`LmCore-v2` 统一发布 smoke 已重新跑通，第二个业务插件 `LMMasterLoot` 的玩家态接入已通过 test-cell READY 验证。
- 本段重点：修复 release wrapper 解析 diagnostics 大 JSON 的问题；`LMMasterLoot` 避免主线程等待玩家态加载/释放，并在真实 test-cell 里注册 `masterloot-player-state` handle。
- 已完成：`PlayerStateTransferIntentStore` 的 MySQL 主键 metadata 查询限定当前 catalog；`Invoke-PlayerStateV2ReleaseSmoke.ps1` 改为临时文件捕获子脚本输出；`Invoke-TestCellLmCoreDiagnostics.ps1` 输出瘦身为命令摘要，不再携带原始 chat JSON。
- 关键决策：diagnostics 的 release 汇总只保留 `command / ok / missing / forbidden / cleanup` 这类稳定字段，原始聊天 JSON 不作为跨脚本 contract。
- 验证记录：`mvn package` 通过 70 tests；`scripts/Test-PlayerStateV2ReleaseSmoke.ps1` 通过；`scripts/Invoke-PlayerStateV2ReleaseSmoke.ps1 -SkipBuild -Json` 输出 `ok=true`，BC success/source-timeout 与 diagnostics 均通过，cleanup 全为 true；`LMMasterLoot` test-cell 验证显示 `registered-handles=1, ready=1`，`LMMasterLoot/masterloot-player-state local=READY`，`papi list` 包含 `lmloot`；复查后已把 `cell-02` 的 `LmCore.jar` 从 `cell-01` 基线恢复为 `1510548` bytes。
- 遗留问题：`LMMasterLoot` 本轮只证明玩家态 READY 与基础命令，未覆盖实际抽奖发奖、背包满掉落、MySQL fail-fast、claimed 并发不超发。
- 下一步：在 `LMMasterLoot` 仓库继续补真实玩家抽奖路径 smoke；继续选择下一个低风险业务插件按 `knowledge/09-player-state-integration-contract.md` 接入 V2。

## 2026-04-27 12:05 +08:00 - V2 独立仓库与首个业务试点

- 当前阶段：`LmCore-v2` 已作为独立仓库承接玩家状态跨服一致性 V2，不再在 `F:/mcplugins/LmCore` V1 内追加 V2 改动。
- 本段重点：V2 已完成 `lease_epoch` fencing、transfer intent、source prepare、target consume、Waterfall intent mode、reaper、schema 护栏、诊断命令和统一发布 smoke；`LmSkillView` 已作为首个业务插件试点接入 V2。
- 已完成：`LmCore-v2` 提交到 `d776505 记录 LmCore V2 试点替代边界`；`LmSkillView` 提交到 `bffccdd 接入 LmCore V2 玩家状态同步`。
- 关键决策：V2 可替代 V1 的范围限定为“已按接入合同完成 smoke 的试点插件”，暂不直接全量替换所有依赖 LmCore 的插件。
- 验证记录：`LmCore-v2` 已通过 `mvn package -DskipTests`；`LmSkillView` 已通过 `mvn test`；`blackboxpro-manual-session` 对 `LmSkillView` 跑通 `open` 和 `close`，`open` 返回 `ok=true / relayOk=true / botReady=true / profileHealthOk=true`，`close` 恢复 test-cell 基线 `LmCore.jar=1510548`。
- 遗留问题：`LmCore-v2` 当前是本地独立 git 仓库，未配置 remote；全量替代 V1 前还需要逐个下游插件跑接入合同、Waterfall bridge e2e 和回滚检查。
- 下一步：按 `knowledge/09-player-state-integration-contract.md` 继续选择低风险业务插件接入 V2；发布前跑 `scripts/Invoke-PlayerStateV2ReleaseSmoke.ps1 -SkipBuild -Json`；确认远端仓库策略后再 push 或迁移默认依赖。
