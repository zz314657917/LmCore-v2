---
title: Current Task
type: task
status: lmcore-refactor-pge-pass
last_verified: 2026-05-10
---

# 背景

`LmCore-v2` 是从 `F:/mcplugins/LmCore` 拆出的 PlayerState V2 独立验证仓库。V2 已完成 lease epoch、transfer intent、source prepare、target consume、Waterfall intent mode、reaper、schema 诊断和统一 release smoke。

# 2026-05-10 当前口径修正

`docs/workflow/status.md` 仍保留 2026-05-06 那轮内部重构 workflow 快照，但当前仓库默认心智已经继续前进：

- 不应再把 `LmCore-v2` 只理解成“内部重构仓库”。
- 当前稳定主线同时包含 PlayerState V2 多服样本、runtime 公共 API、安全 `ExecutionService` 和多批下游接入事实。
- 后续续做时，优先把本文件与 `knowledge/05-current-focus.md` 当作当前事实源，再把 `docs/workflow/status.md` 视为历史门禁记录。

# 2026-05-06 P1/P2 内部重构收口

本轮按 P/G/E 多 agent 计划完成 `PlayerState -> Command -> Database` 三块内部结构拆分，目标是降低大类职责而不改变运行合同。

- PlayerState：新增 `PlayerStateCoordinatorSchema`、`PlayerStateOperationQueue`、`PlayerStateSessionRepository`，`DefaultPlayerStateSyncService` 仍保留 facade、handle 编排、transfer fail-closed、dirty 保存和 reaper 聚合；本轮未抽 `DefaultPlayerStateHandle`。
- Command：`LmCoreCommand` 收缩为 `/lmcore` 单入口 router，新增 `LmCoreCommandContext`、`LmCoreSubCommand` 和各子命令类；`LmCorePlugin` 仍只注册同一个 executor/tab completer。
- Database：新增 `DatabaseProfileSettings`、`DatabaseProfileState`、`DatabaseProfileLoader`、`DatabaseProfileFactory`，`DefaultDatabaseService` 保留 `synchronized reload`、`volatile` 状态发布、fallback 和状态消息 facade。
- 范围约束：未修改 `cc.mcstory.lmcore.api.*`、`config.yml`、`plugin.yml`、`waterfall-bridge/**`；未做 Economy provider 策略化或 Execution step handler 策略化。
- 验收：`cmd.exe /d /s /c "mvn test"` 通过 121 tests；`cmd.exe /d /s /c "mvn -f waterfall-bridge/pom.xml test"` 通过 10 tests；`git diff --check` 通过，仅有 Git CRLF 提示。
- 未验证：本轮按计划没有运行 `mvn package`，因此没有复制新 jar 到本地测试服，也没有做 test-cell 运行态 smoke。

# 当前目标

PlayerState V2 已从单服业务试点推进到真实多服业务专项，并已补上同一玩家、同一 source/target 中两个业务 handle 并存的 BC smoke。当前多服矩阵已经覆盖：

- `LmWiki`：图鉴进度跨服 transfer / READY 恢复。
- `LMMasterLoot`：source 抽奖、claimed 原子占位、target 转服后二次尝试不超发。
- `SkinWardrobe`：source 装备时装与变体、target 转服后玩家态 READY、业务 debug 可见装备状态、SQL 装备行保持一致。
- 多 handle 并存：同一玩家 `zzzderk` 在 `cell-02 -> cell-03` 同时启用 `LMMasterLoot/masterloot-player-state` 与 `LmSkinWardrobe/skin-wardrobe-player-data`，验证 transfer、READY、dirty 和数据库证据互不干扰。
- `LMMasterLoot` 双服 claimed 并发：source 玩家 `zzzderk` 与 target 玩家 `zzztarget` 分别在 `cell-02` / `cell-03` 近同时点击同一个 `global-limit: 1` 奖励，最终 `claimed_count=1`、`win_records_summary=1`、两个玩家抽奖次数合计为 `1`。

同时，本轮新增 `LmCore` runtime 规则计算与显式动作执行边界，作为下游插件共享的只读表达式、条件判断、经济/物品动作和玩家可见反馈执行基础设施。

# 本次已完成

- 新增 `ExpressionService` / `RuleService` / `ActionService` 公共 API：表达式和规则只读，动作必须由业务插件显式执行。
- 新增 `CostService` / `RewardService` 公共 API：业务插件首选通过 `CostService.validate/charge` 做经济消耗，通过 `RewardService.validate/grant` 做经济/物品奖励；当前实现委托底层 `ActionService`。
- 新增 `ExecutionService` 公共 API：业务插件可显式执行 `message`、`broadcast/messageAll`、`actionBar/actionBarAll`、`title/titleAll`、`sound`、`closeInventory` 和计划式 `delay`，请求同样要求 `source / reason / traceId`；`validate` 不产生副作用，`execute` 才发送消息、播放声音、关闭 GUI 或通过 scheduler 延后后续步骤。
- 新增 `internal/runtime` 默认实现：支持 `formula`、`min/max`、`randomInt/randomDouble`、`weight`、`date/timestamp`、`papi`、`permission`、`balance`、`has`。
- `ExpressionResult` 保留外部调用的原始表达式；`ActionService.validate` 不产生副作用；`execute` 会在校验通过后执行经济/物品动作，并按最终解析出的经济金额再次校验正数和余额，后续步骤失败时对已完成的经济扣款做 best-effort 退款。
- `/lmcore runtime eval <玩家> <表达式>` 已作为只读诊断入口接入；`/lmcore status` 和 diagnostics 会输出 runtime 状态。
- `scripts/Invoke-TestCellLmCoreDiagnostics.ps1` 已把 runtime eval 纳入真实 test-cell 诊断 smoke；脚本会临时给 bot 玩家写入 `ops.json` 并通过 snapshot 恢复，避免管理员诊断命令因权限不足误判。
- `README.md`、`src/main/resources/config.yml`、`knowledge/05-current-focus.md` 已同步“表达式无副作用、消耗/奖励/动作显式执行”的边界。
- `Lmshop` 已作为首个下游 runtime 接入样本：购买成交扣款从直接 `EconomyService.withdraw(...)` 迁移到 `CostService.charge(...)`，并通过 `PurchaseCostCharger` / `LmCorePurchaseCostCharger` 保持业务边界。
- `Lmshop` 已接入 `ExecutionService` 作为购买成功后的可选玩家反馈：只在发货命令派发并写入 `DELIVERY_DISPATCHED` 后调用，适配器先 `validate(...)` 再 `execute(...)`，默认配置关闭，GUI/PAPI/token 渲染仍只读。
- `LMMasterLoot` 已接入 `ExecutionService` 作为抽奖成功后的可选玩家反馈：只在真实发奖与中奖记录写入后调用，默认只开玩家 actionbar，稀有全员公告默认关闭。
- `LmVIP` 已接入 `ExecutionService` 作为 VIP 成功路径玩家反馈：反射调用 LmCore 服务，只在充值入账、等级变化、奖励领取成功、手动权益刷新成功后触发，失败/重复/GUI/PAPI/预览路径不执行。
- `LmBattlePass` 已接入 `ExecutionService` 作为通行证领奖成功反馈：只在领取记录保存成功后触发 `reward-claim`，先 `validate(...)` 再 `execute(...)`，产物 `plugin.yml` 已生成 `softdepend: LmCore`。
- `LmQuestTracker` 已接入 `ExecutionService` 作为 Chemdah 任务完成反馈：只在 `QuestEvents.Complete.Post` 后触发，适配器先 `validate(...)` 再 `execute(...)`，配置支持 `source/reason/steps`，LmCore 缺失时降级为 no-op。
- 2026-04-30 review hardening 已收口：`PlayerDirectoryService` 主线程不再直接做 bridge socket 查询，优先读 bridge cache 或本服 fallback 并异步刷新；`DefaultDatabaseService.reload()` 对配置未变且旧连接池可用的 profile 复用 `ProfileState`；PlayerState coordinator schema ready 状态提升到 service 级按数据库去重；`PlayerStateHandle` / `PlayerStateStore` Javadoc 明确 snapshot 是引用语义；AI HTTP 错误体截断到 500 字符。
- 2026-04-30 Redis 事件总线补齐 wildcard topic：`RedisEventService.subscribe(...)` 的 topic 现在支持 `*` glob；无 `*` 保持大小写不敏感精确匹配，`player.*` 可收到 `player.login` / `player.server-change` 这类事件。dispatch 不再只查 envelope topic 的精确 bucket，而是遍历订阅桶后按 `RedisTopicRoutingRules.matches(...)` 过滤。
- 新增 `scripts/Invoke-PlayerStateV2LmWikiBcSmoke.ps1` 和 `scripts/Invoke-PlayerStateV2LmWikiBcHook.ps1`，把 `LmWiki` 作为首个真实业务多服 smoke 场景。
- 扩展 `F:/mcplugins/BlackBoxPro-dev-2.0/scripts/test-cells/Run-TestCellBcSmoke.ps1`：支持 before/after transfer hook、外部 prepare/restore 复用，以及 helper jar 清理等待/重试。
- `LMMasterLoot` 仓库新增并跑通 `Invoke-PlayerStateV2LMMasterLootBcSmoke.ps1` / hook：`cell-04 -> cell-03`，source 抽中 `BC_LIMITED_REWARD`，target 可见 `draw_count=1`，二次尝试后 `claimed_count=1`。
- `SkinWardrobe` 仓库新增并跑通 `Invoke-PlayerStateV2SkinWardrobeBcSmoke.ps1` / hook：`cell-04 -> cell-03`，source `/sw give` + `/sw selectvariant ... black` 后转服，target `/sw debug` 与 PlayerState 诊断均通过，SQL 证据为 `lmsw_player_equipped / E5B8BDE5AD90 / test_hat_20260101_variant / black`。
- `LmCore-v2` 新增 `scripts/Invoke-PlayerStateV2MultiHandleBcSmoke.ps1` 和 `scripts/Invoke-PlayerStateV2MultiHandleBcHook.ps1`，把 `LMMasterLoot` 与 `SkinWardrobe` 放进同一个 BC/test-cell 场景验证。
- 多 handle smoke 已通过 `cell-02 -> cell-03`：source 侧 `registered-handles=2, ready=2`，target 侧经 `/sw debug` 与 `/lmml count` 触发业务加载后两个 handle 均为 `local=READY, dirty=false`，transfer history 中两个 plugin/state key 均为 `state=COMMITTED`。
- 修复 `DefaultPlayerStateSyncService` 的保存契约缺陷：`saveNow()` / `prepareTransferNow()` 在保存过程中如果业务再次 `setSnapshot()`，提交旧 snapshot 后不再无条件清掉 dirty，而是按 `entry.snapshot != snapshot` 保留下一次保存需求。
- `LMMasterLoot` concurrent claimed smoke 已通过真实双服双玩家近同时点击；该专项同时验证了 LmCore PlayerState 在并发抽奖、target release 与 source transfer 后没有吞掉 dirty。
- 支持 `LmSquad` 1.20.1 / Arclight smoke 时，修复 `DefaultCompatService` 对 `Material.matchMaterial(...)` 的空值/旧材质名兼容：Arclight 1.20.1 对旧材质名可能直接抛 NPE，现在会安全回退到 fallback。
- 新增 `knowledge/11-runtime-extension-contract.md` 和 `knowledge/12-runtime-execution-module.md`：自定义变量继续走 `ExpressionService.registerProvider(...)`；内置 `ExecutionService` 只做安全玩家可见动作；`delay` 只通过 Bukkit scheduler 延后后续步骤；任意 console/op/command/chat/kick/stp 默认不开放。
- 本轮继续收口 `Lmshop` Sprint 2：`cell-02` 曾阻塞在 BlackBoxPro action relay；随后使用 `cell-05` 重跑，relay 健康、分类 PAPI token parse 无副作用、Vault 实付、`player_currency:gold` 实付、PlayerPoints 余额不足失败和重复 token 拒绝均有运行态证据。测试后已恢复临时 jar/config/SQLite/DB 记录并释放 `cell-05`。
- 2026-04-30 已在 `cell-01` 继续补齐首批下游 `ExecutionService` 运行态验收：`Lmshop` 命令购买成功反馈、`LmVIP` 充值/领奖反馈、`LmBattlePass` GUI 领奖反馈、`LMMasterLoot` GUI 抽奖反馈均有真实触发证据；`LmQuestTracker` 只覆盖 validate/open/debug 只读路径无副作用，真实 Chemdah 完成反馈因缺少可控完成 fixture 标记为 `BLOCKED`。
- 本轮没有扩展 `LmCore-v2` 新能力，没有开放任意命令、OP、权限组、经验、自定义 action provider 或跨服传送；验收范围只限已接入插件的玩家可见反馈链路。
- 2026-05-01 第二批下游分批接入已完成运行态 smoke：`LmSkillView` 在隔离 worktree 完成技能升级成功反馈接入并于 `cell-01` 验证真实 `/upgrade codex_skill3` 成功路径触发 `LMEXEC SKILL skill=codex_skill3 level=2`；重复升级返回“技能已达最高等级”且未再次触发反馈。`LmPlayerTalent/taboolib-poc` 完成 GUI 按钮成功反馈接入并于 `cell-01` 验证真实 `/lmpt open`、slot 13 放入 `DIAMOND_SWORD`、点击 slot 15 成功路径触发 `upgrade-success` 与 `LMEXEC TALENT button=upgrade item=DIAMOND_SWORD`；无输入失败路径未触发新反馈。两者默认配置仍关闭，均只在真实成功路径后 `validate(...) -> execute(...)`。
- 2026-05-01 第二批分支已收口：`LmSkillView` 的 `codex/lmcore-exec-feedback-lmskillview` 已快进合并到 `main`，隔离 worktree 已移除，功能分支已删除；`LmPlayerTalent` 的 `codex/lmcore-exec-feedback-lmplayertalent` 已快进合并到 `main` 并删除。合并后分别重跑 `LmSkillView mvn test && mvn package -DskipTests` 与 `LmPlayerTalent/taboolib-poc gradlew.bat build --rerun-tasks`，均通过。
- 2026-05-01 只读评估结论：`LmRandomDungeon` 与 `Lmwiki` 技术上适合后续接入 `ExecutionService`，但当前各自有未提交主线改动并覆盖同一批入口文件，本批延后，不把它们写成已接入。

# 已确认事实

- 本阶段继续 Maven，不迁 Gradle。
- 本次新增 runtime public API；PlayerState V2 public API 未改。
- BC / Forge / 1.12.2 连接动作继续使用 `localhost:25645`。
- 多服 smoke 均复用 BlackBoxPro BC/test-cell 基础设施，不手写平行启动系统。
- hook 输出需要保持 ASCII/摘要化；中文断言值不能进入跨脚本 JSON，否则 Windows 编码边界会破坏父脚本 JSON 解析。
- 多 handle 场景只在 smoke 临时 cell 配置里把 transfer barrier 超时提高到 `30000ms`；仓库默认配置不变。原因是两个业务插件同时写入和转服时，`5000ms` 容易误伤 target 首次加载。
- `SkinWardrobe` 当前没有 PlayerJoin 自动 ensure；target 侧需要先用 `/sw debug` 触发业务加载，再做双 handle READY 断言。这是业务接入行为观察点，不是 `LmCore-v2` public API 变更。
- `LmCore-v2 mvn package` 曾在全量测试中命中一次 `releaseAllTimeoutDoesNotDeleteSessionAfterBlockedDeleteCompletes` 时序失败；单测复现和随后全量 `mvn package` 均通过，当前先记录为测试时序抖动观察点。
- `DefaultPlayerStateSyncServiceTest.snapshotUpdateDuringInFlightSaveIsPersistedByNextSave` 已覆盖保存中再次更新 snapshot 的 dirty 保留场景。
- 2026-04-28 已按顺序复核 `LmAiSupport`、`LmAuditWatch`、`LmPlayerTalent`、`Lmshop`、`LmWeChat`、`xchat`：这些插件即使有数据库或持久化需求，也不应为了“有数据库”强行接入 PlayerState V2。PlayerState V2 只接“玩家个人可变状态 + 跨服会话一致性”，审计流水、订单/限购、聊天/好友、知识库、token、presence 和目录投影继续以业务数据库、Redis 或现有服务为真相源。
- 2026-04-28 基础能力优先接入计划已按顺序收口：`LmAiSupport`、`LmAuditWatch`、`Lmshop` 继续通过本地 Maven 坐标消费 `cc.mcstory:lm-core:1.1.0-SNAPSHOT`，该坐标已由 `LmCore-v2 mvn clean install -DskipTests` 更新；`LmWeChat` 与 `xchat` 的本地 systemPath 已切到 `F:/mcplugins/LmCore-v2/target/lm-core-1.1.0-SNAPSHOT.jar`；`LmPlayerTalent/taboolib-poc` 保持无 `LmCore`、无 `Vault`、无 `PlayerPoints`。
- 本轮基础能力接入没有新增任何 `PlayerStateHandle`。运行态复核中 `/lmcore status` 仍显示 `Player state sync: registered-handles=0, ready=0`，符合“基础服务先接，玩家状态后续按真实需求专项接入”的边界。
- 2026-04-28 已追加 `LmVIP` 基础能力接入验证：`LmVIP` Gradle 编译依赖通过本地 Maven 坐标 `cc.mcstory:lm-core:1.1.0-SNAPSHOT` 消费 `LmCore-v2`，运行时仍依赖插件名 `LmCore` 与 `LuckPerms`，数据库继续走业务表 `lmvip_*`，不新增 `PlayerStateHandle`。

# 待验证点

- `LMMasterLoot` 已覆盖转服后二次尝试不超发和两个后端近同时点击不超发；尚未做多轮 / 更多玩家 / 长时间 claimed 压测。
- `SkinWardrobe` 已覆盖命令驱动的跨服装备状态恢复；Germ GUI 跨服打开后的预览截图和变体按钮 hit-test 仍是后续专项。
- `LmWiki` 的 YAML legacy 迁移真实 test-cell 场景未单独覆盖。
- runtime 第三阶段已开放安全 `ExecutionService` v1，并补齐 `messageAll/msgAll`、`actionAll/actionbarAll`、`titleAll` 这类低风险全员可见反馈；本轮已补计划式 `delay`，仅通过 Bukkit scheduler 延后后续步骤，不阻塞线程。尚未开放命令奖励、权限组、经验奖励、自定义动作注册、业务插件自定义动作 provider 和跨服传送。
- `Lmshop` 首个下游接入仍是 partial pass：分类 PAPI token、Vault、`player_currency:gold`、PlayerPoints 余额不足已经在 `cell-05` 覆盖；2026-04-30 `cell-01` 命令购买成功反馈也已验证；真实 Germ 坐标点击仍未触发 `clickDos`，发货命令内部成功判定也尚未关闭。
- `LmVIP`、`LmBattlePass`、`LMMasterLoot` 的 `ExecutionService` 成功路径已有 test-cell 运行态证据；重复订单、重复领取或只读打开路径未观察到二次反馈副作用。
- `LmQuestTracker` 的 validate/open/debug 只读路径未触发 `LMEXEC QUEST`；真实 Chemdah 完成事件反馈尚缺稳定 fixture，因此保持 `BLOCKED`，不能写成完成。
- `LmSkillView` 与 `LmPlayerTalent/taboolib-poc` 已在 `cell-01` 开启临时 `execution-feedback.enabled=true` 完成运行态 smoke，并已合并回各自主线；成功路径触发玩家可见反馈，重复/失败路径未观察到反馈副作用。`LmSkillView` 本轮使用测试服临时最小配置绕过 cell 内旧配置 YAML 解析问题，结束后已恢复原配置。
- `LmRandomDungeon` 后续接入前需先提交或收口 Sprint 16 模板点编辑器改动；`Lmwiki` 后续接入前需先提交或收口 PlayerState V2 改动。
- 本轮 review hardening 已完成单元级验证，尚未做真实 Waterfall bridge socket、真实 AI 接口或 test-cell 运行态 smoke；如果要发测试服，再按部署流程另跑 runtime smoke。
- 是否把多 handle BC smoke 收进 release smoke 的慢速可选阶段仍未定，默认不进入快速路径。
- 是否给 `SkinWardrobe` 增加 PlayerJoin 自动 ensure 需要回到该业务仓库单独评估。

# 当前结论

PlayerState V2 现在已有三条真实业务多服 e2e 样本、一个真实多 handle 并存样本，并已通过 `LMMasterLoot` 真实双服 claimed 并发样本。runtime 公共底座已补上真实 test-cell 命令 smoke，第二阶段 `CostService` / `RewardService` 已进入 action-backed MVP；第三阶段已新增安全 `ExecutionService`，默认仍不开放任意命令执行。`delay` 只作为安全编排步骤，原始返回值只代表前置步骤和计划接受，延迟后的失败走日志。已完成运行态验收的下游反馈链路包括 `LmVIP`、`LmBattlePass`、`LMMasterLoot`、`LmSkillView`、`LmPlayerTalent`，`Lmshop` 购买反馈通过但 Germ 真实点击仍阻塞，`LmQuestTracker` 真实完成事件因缺 fixture 保持 `BLOCKED`。

# 下一步

1. 如果继续 runtime 计划，优先收口 `Lmshop` Sprint 2 的真实 Germ 点击验收：当前 Germ 页面能打开并截图，但 `click_screen_at` / `move_mouse + click_mouse` 未触发 `clickDos`。支付矩阵和命令购买反馈已不再是当前阻塞。
2. 为 `LmQuestTracker` 准备可控 Chemdah 任务完成 fixture，再验证 `QuestEvents.Complete.Post` 后的 `ExecutionService` 反馈；在此之前只能记录只读路径无副作用。
3. 决定是否把业务 BC smoke 作为 release smoke 的可选慢速阶段；默认不放入快速默认路径。
4. 如继续做 `LMMasterLoot`，优先补多轮 / 更多玩家 claimed 压测，并观察 GUI 剩余数量刷新。
5. 单独评估 `SkinWardrobe` 是否需要 PlayerJoin 自动 ensure，避免 target 首个业务命令才触发玩家态加载。
6. 单独复核 `DefaultPlayerStateSyncServiceTest.releaseAllTimeoutDoesNotDeleteSessionAfterBlockedDeleteCompletes` 的时序稳定性，避免偶发失败影响后续自动 smoke。
7. 如继续找下一批 V2 接入对象，优先从任务进度、等级、解锁、统计值这类玩家个人 snapshot 插件筛选；不要把“需要数据库”的插件自动列为 PlayerState 候选。

# 验证记录

- `F:/mcplugins/LmCore-v2`: `mvn "-Dtest=RedisTopicRoutingRulesTest,DefaultRedisEventServiceTest" test` 通过，3 tests；覆盖 exact topic 不误匹配、`player.*` wildcard 匹配、dispatch 同时投递精确订阅和 wildcard 订阅。
- `F:/mcplugins/LmCore-v2`: `mvn test` 通过，112 tests。
- `F:/mcplugins/LmCore-v2`: `mvn "-Dtest=DefaultPlayerDirectoryServiceTest" test` 通过，3 tests；新增回归覆盖主线程 cache/local fallback、bridge 关闭时走注入 local source、异步 refresh 调度失败后可重试。
- `F:/mcplugins/LmCore-v2`: `mvn "-Dtest=DefaultPlayerDirectoryServiceTest,DefaultDatabaseServiceTest,DefaultAiServiceTest,DefaultPlayerStateSyncServiceTest" test` 通过，51 tests。
- `F:/mcplugins/LmCore-v2`: `mvn test` 通过，110 tests。
- `F:/mcplugins/LmCore-v2`: `mvn "-Dtest=DefaultExecutionServiceTest" test` 通过，9 tests；覆盖 validate 不发消息、execute 发送 message/actionbar/title/sound/close、broadcast 和 `messageAll/msgAll` 无玩家上下文发送给在线玩家、`actionAll/titleAll` 全员发送、`[console]` 解析后 validate 明确失败且无副作用、`[delay]` validate 不调度、execute 只立即执行前置步骤并把后续放入 scheduler、非法 delay 无副作用失败、scheduler 异常被包装为失败结果而不是向业务插件抛出。
- `F:/mcplugins/LmCore-v2`: `mvn test` 通过，104 tests。
- `F:/mcplugins/LmCore-v2`: `mvn package` 通过，104 tests，并复制 `LmCore.jar` 到 `F:/minecraft/server/paper-1.12.2/plugins`。
- `F:/mcplugins/LmCore-v2`: `mvn "-Dtest=DefaultExpressionServiceTest,DefaultRuleAndActionServiceTest,LmCoreCommandTest" test` 通过，21 tests。
- `F:/mcplugins/LmCore-v2`: `mvn test` 通过，93 tests。
- `F:/mcplugins/LmCore-v2`: `mvn package` 通过，93 tests，并复制 `LmCore.jar` 到 `F:/minecraft/server/paper-1.12.2/plugins`。
- `F:/mcplugins/LmCore-v2`: `mvn "-Dtest=DefaultCostAndRewardServiceTest,DefaultRuleAndActionServiceTest,LmCoreCommandTest" test` 通过，18 tests。
- `F:/mcplugins/LmCore-v2`: `mvn test` 通过，95 tests。
- `F:/mcplugins/LmCore-v2`: `mvn package` 通过，95 tests，并复制 `LmCore.jar` 到 `F:/minecraft/server/paper-1.12.2/plugins`。
- `F:/mcplugins/LmCore-v2`: 新增 `knowledge/11-runtime-extension-contract.md`，本轮为文档合同变更，未新增 runtime 第三阶段代码。
- `F:/mcplugins/LmCore-v2`: `scripts/Invoke-TestCellLmCoreDiagnostics.ps1 -CellId cell-04 -SkipBuild -Json` 通过，`ok=true`；`lmcore status`、`lmcore playerstate schema`、`lmcore runtime eval zzzderk {formula:100+20}` 三个命令均通过，runtime eval 返回 `value=120`，cleanup 显示 `deploymentRestored=true`、`cellStopped=true`、`leaseReleased=true`、`diagnosticDatabaseDropped=true`。
- `F:/mcplugins/Lmshop` closeout 复测尝试：`cell-02` 临时同步当前 `LmCore.jar` / `LmShopBridge.jar`、临时调整 `PlayerCurrency` 和商城测试配置后，服务端启动到 `LmCore runtime: costs=enabled, rewards=enabled` 且 economy providers 为 `[vault, player_points, player_currency]`；随后 BlackBoxPro `query_player_state` relay 超时，脚本在进入 PAPI/payment 命令前超时。已 stop + restore + release，端口 `25575/38090/38091` 无监听。
- `F:/mcplugins/Lmshop` relay 探针：在不改文件的情况下执行 `Invoke-TestCell.ps1 -Mode ensure -CellId cell-02 -SkipRelayCheck` 后，`chat_command` / `query_chat_history` 探针仍超时；已 stop + release，端口 `25575/38090/38091` 无监听。
- `F:/mcplugins/Lmshop` `cell-05` closeout retest：relay `query_player_state` / `chat_command` / `query_chat_history` 均通过；`/papi parse zzzderk %lmshop_category_slot_1_payment_2_buy_token%` 返回 token 且订单仍为 0；Vault 实付生成 `#1 [DELIVERY_DISPATCHED] category / quantum_solar / vault 10` 且 `money` 余额 `100 -> 90`；`player_currency:gold` 实付生成 `#2 [DELIVERY_DISPATCHED] category / quantum_solar / player_currency:gold 5` 且 `gold` 余额 `100 -> 95`；PlayerPoints 为 0 时购买 slot2 返回“余额不足”，订单仍只有两条成功派发记录；重复 gold token 被拒且订单数量不变。
- `F:/mcplugins/Lmshop` `cell-05` cleanup：已 stop + release，`25605/38120/38121` 无监听；临时 active `LmShopBridge.jar` 已删除，`LmCore/config.yml`、`LmShopBridge` 数据目录、PlayerCurrency/PlayerPoints SQLite、`ops.json` 均恢复；本轮本地 dev DB 生成的 Lmshop 测试订单 `#1/#2` 已删除。
- `F:/mcplugins/Lmshop` 2026-04-30 `cell-01` ExecutionService runtime：`/papi parse zzzderk %lmshop_category_slot_1_vault_buy_token%` 返回 token 后订单仍为 0；`/lmshop buy 1 vault <token>` 后出现 `LMEXEC SHOP order=3 currency=vault amount=10`、actionbar `购买成功 quantum_solar / 10 vault`，订单 `#3 [DELIVERY_DISPATCHED] category / quantum_solar / vault 10`。Germ 页面可见并截图，但坐标点击未触发 `clickDos`，订单仍为 0，因此 Germ 点击仍是 `BLOCKED`。
- `F:/mcplugins/LmVIP` 2026-04-30 `cell-01` ExecutionService runtime：`/vipadmin season start exec-115938 Exec115938`、`/vipadmin points add zzzderk recharge 100 codex exec-order-115938 execution-smoke` 后出现充值成功提示和 actionbar；重复同 order 被判定重复且无第二次反馈；`/vip claim daily` 成功后出现领取成功 actionbar，重复领取只返回“已领取”且无第二次奖励反馈。
- `F:/mcplugins/LmBattlePass` 2026-04-30 `cell-01` ExecutionService runtime：`/lmbp open` 后点击 GUI slot 10 首次领奖出现 `LMEXEC BP line=free level=1` 和成功提示；重复点击返回“你已经领取过这个奖励了”，未再次出现 `LMEXEC BP`。本轮观察到默认奖励命令里 `%player%` 未替换导致服务器提示找不到玩家，这是业务 reward 模板问题，不是 ExecutionService 边界问题。
- `F:/mcplugins/LmQuestTracker` 2026-04-30 `cell-01` read-only runtime：`/lmquesttracker validate`、`/lmquesttracker`、`/lmquesttracker debug 1001` 未触发 `LMEXEC QUEST`；真实 Chemdah 任务完成事件未覆盖，原因是本轮缺少可控完成 fixture，状态为 `BLOCKED`。
- `F:/mcplugins/LMMasterLoot` 2026-04-30 `cell-01` ExecutionService runtime：GUI 打开奖池后点击单次抽奖成功，出现中奖、奖励入背包、`LMEXEC LOOT reward=太阳能X lootbox=太阳能藏宝箱` 和 actionbar `Roll complete: 太阳能X`；稀有公告默认关闭未专项开启。
- `C:/Users/Administrator/.codex/worktrees/lmskillview-exec-feedback` 2026-05-01 `cell-01` ExecutionService runtime：临时 `codex` 技能组与 item-cost 升级配置，`/upgrade codex_skill3` 成功后出现 `LMEXEC SKILL skill=codex_skill3 level=2`；重复 `/upgrade codex_skill3` 返回“技能已达最高等级”且未再次出现 `LMEXEC SKILL`。本轮 cell 内旧 `LmSkillView/config.yml` 有 YAML 解析问题，smoke 仅使用临时最小配置，cleanup 后已恢复原配置。
- `F:/mcplugins/LmPlayerTalent` 2026-05-01 `cell-01` ExecutionService runtime：临时开启 `execution-feedback` 且移除支付要求，真实 `/lmpt open` 打开 GUI 后 slot 13 放入 `DIAMOND_SWORD`、点击 slot 15 触发 `upgrade-success` 与 `LMEXEC TALENT button=upgrade item=DIAMOND_SWORD`；移除输入物品后再次点击未产生新聊天消息，未触发 `LMEXEC TALENT`。
- 2026-05-01 第二批 ExecutionService runtime cleanup：`cell-01` 已 stop + release，租约为空；端口 `25570/38080/38081` 均无监听；临时 `LmCore.jar`、`LmSkillView`、`LmPlayerTalent`、`ops.json`、测试配置、玩家数据与临时禁用的 `LmRandomDungeon` jar 均已恢复。
- 2026-04-30 runtime acceptance cleanup：`cell-01` 已 stop + release，端口 `25570/38080/38081` 无监听；临时 jar、配置、SQLite、`ops.json`、临时 Germ 模板均已恢复或删除；本轮 dev DB 生成的 `lmshop_order id=3`、`lmvip` 测试 season/order/account/claim、`lmml_player_state` 测试行已清理，复查目标测试标记剩余为 0。
- `F:/mcplugins/Lmshop`: `mvn -Dtest=LmCorePurchaseCostChargerTest,ShopPurchaseServiceTest test` 通过，14 tests。
- `F:/mcplugins/Lmshop`: `mvn test` 通过，48 tests。
- `F:/mcplugins/Lmshop`: `mvn package -DskipTests` 通过，并复制 `LmShopBridge.jar` 到本地 Paper 插件目录。
- `F:/mcplugins/Lmshop` CostService 运行态补测：`cell-01` 同步当前 `LmCore.jar` / `LmShopBridge.jar` 和 `offers/solar.yml` 后，`/lmshop smart buy 1 <token>` 新增订单 `#7 [DELIVERY_DISPATCHED] smart / solar_pack / player_points 50`；重复 token 被拒且最新订单仍为 `#7`；测试后 `cell-01` 已 stop + release，`25570/38080/38081` 无监听。
- `F:/mcplugins/LmCore-v2/scripts/Invoke-TestCellLmCoreDiagnostics.ps1 -CellId cell-01 -SkipBuild -Json`: 通过，`ok=true`；`lmcore status`、`lmcore playerstate schema`、`lmcore runtime eval zzzderk {formula:100+20}` 三个命令均通过，runtime 断言命中 `original={formula:100+20}` 与 `value=120`；cleanup 显示 `deploymentRestored=true`、`cellStopped=true`、`leaseReleased=true`、`diagnosticDatabaseDropped=true`。
- `F:/mcplugins/LmCore-v2`: `mvn package` 通过，70 tests。
- `F:/mcplugins/LmCore-v2/waterfall-bridge`: `mvn package` 通过，10 tests。
- `F:/mcplugins/SkinWardrobe`: `mvn package -DskipTests` 通过，产物 `target/LmSkinWardrobe-1.0.0.jar`。
- `F:/mcplugins/SkinWardrobe/scripts/Invoke-PlayerStateV2SkinWardrobeBcSmoke.ps1 -BotCellId cell-04 -SourceBackendId cell-04 -TargetBackendId cell-03 -SkipBuild -Json`: `ok=true`，`bcConnect=localhost:25645`，`bcSmoke.ok=true`，`databaseEvidence.ok=true`。
- SkinWardrobe 关键断言：`/lmcore status` 包含 `registered-handles=1, ready=1`；`/lmcore playerstate status zzzderk` 包含 `LmSkinWardrobe/skin-wardrobe-player-data local=READY, dirty=false`；`/lmcore playerstate transfers zzzderk 5` 包含 `source=cell-04,target=cell-03,state=COMMITTED`。
- SkinWardrobe SQL 证据：`lmsw_player_equipped category_hex=E5B8BDE5AD90, skin_id=test_hat_20260101_variant, variant_id=black`。
- SkinWardrobe 收尾复查：`cell-03/cell-04` 无租约；端口 `25645/25595/38110/38111/25585/38100/38101` 均未监听；`.codex-smoke-backup`、`TestCellBcBridgeHelper.jar`、`start-bc-backend-*.cmd` 均不存在；测试玩家 `lmsw_player_*` 与 `lmcore_player_state_*` 行计数均为 0。
- `F:/mcplugins/LMMasterLoot/scripts/Invoke-PlayerStateV2LMMasterLootBcSmoke.ps1 -BotCellId cell-04 -SourceBackendId cell-04 -TargetBackendId cell-03 -SkipBuild -Json`: 子智能体报告 `ok=true`，target 二次尝试后 `claimed_count=1`，cleanup 无残留。
- `F:/mcplugins/LmCore-v2/scripts/Invoke-PlayerStateV2MultiHandleBcSmoke.ps1 -BotCellId cell-02 -SourceBackendId cell-02 -TargetBackendId cell-03 -SkipBuild -Json`: `ok=true`，`bcConnect=localhost:25645`，cleanup 中 `bcStopped=true, prepareRestored=true, artifactsRestored=true, databaseRowsReset=true`。
- 多 handle SQL 证据：`lmsw_player_equipped category_hex=E5B8BDE5AD90, skin_id=test_hat_20260101_variant, variant_id=black`；`lmml_player_state lootbox_id=test, draw_count=1`；`lmloot_bctest_claimed_records reward_name=BC_LIMITED_REWARD, claimed_count=1`；`lmloot_bctest_win_records row_count=1`。
- 2026-04-28 收尾复查：`cell-02/cell-03` 无租约；端口 `25645/25575/38090/38091/25585/38100/38101` 均未监听；相关 `.codex-smoke-backup`、`TestCellBcBridgeHelper.jar`、`start-bc-backend-*.cmd` 均不存在；测试玩家 `lmsw_player_*`、`lmml_player_state`、`lmloot_bctest_*`、`lmcore_player_state_*` 行计数均为 0 或临时表已不存在。
- PowerShell AST 复查：`Invoke-PlayerStateV2MultiHandleBcSmoke.ps1` 与 `Invoke-PlayerStateV2MultiHandleBcHook.ps1` 均为 `errorCount=0`。
- `F:/mcplugins/LmCore-v2`: `mvn -Dtest=DefaultPlayerStateSyncServiceTest test` 通过，43 tests。
- `F:/mcplugins/LmCore-v2`: `mvn package -DskipTests` 通过，重新生成 `target/lm-core-1.1.0-SNAPSHOT.jar`。
- `F:/mcplugins/LMMasterLoot`: `mvn test` 通过，12 tests；`mvn package -DskipTests` 通过。
- `F:/mcplugins/LMMasterLoot/scripts/Invoke-PlayerStateV2LMMasterLootBcSmoke.ps1 -BotCellId cell-02 -SourceBackendId cell-02 -TargetBackendId cell-03 -ConcurrentClaim -SkipBuild -Json`: `ok=true`，DB 证据为 `lmml_player_state_draw_sum=1`、`lmloot_bctest_claimed_records claimed_count=1`、`lmloot_bctest_win_records_summary=1`，中奖者为 `zzztarget`。
- 2026-04-28 concurrent claimed 收尾复查：`cell-02/cell-03` 无租约；端口 `25645/25575/38090/38091/25585/38100/38101` 均未监听；两个测试玩家 `lmml_player_state` 残留为 0，`lmloot_bctest_claimed_records` / `lmloot_bctest_win_records` 临时表不存在。
- `F:/mcplugins/LmCore-v2`: `mvn clean install -DskipTests` 通过；`mvn package` 通过，71 tests。
- `F:/mcplugins/LmAiSupport`: `mvn test` 通过，8 tests；`mvn package` 通过，8 tests。
- `F:/mcplugins/LmAuditWatch`: `mvn test` 通过；`mvn package` 通过，多模块构建成功。
- `F:/mcplugins/LmPlayerTalent/taboolib-poc`: `.\gradlew.bat test` 通过；`.\gradlew.bat build` 通过；`rg "LmCore|Vault|PlayerPoints|LegendCore|LegendWarehouse|lm-core|cc\.mcstory"` 在活动源码和 Gradle 文件无命中。
- `F:/mcplugins/Lmshop`: `mvn test` 通过，42 tests；`mvn package -DskipTests` 通过。
- `F:/mcplugins/LmWeChat`: `py -3 -m pytest scripts/tests/test_run_lmwechat_blackbox_smoke.py` 通过，35 tests；`mvn -DforkCount=0 test` 通过，126 tests；`mvn package -DskipTests` 通过；BlackBox `smoke / persistence / redis / two-player` 均 `outcome=passed`。
- `F:/mcplugins/xchat`: `mvn compile` 通过；`mvn package -DskipTests` 通过并复制 `xchat.jar`；test-cell `cell-05` 临时部署 `LmCore-v2 + xchat + LmWeChat` 后 `Xchat v1.1-SNAPSHOT` enabled，`/xchat`、`/xchat all`、`/xchat local`、`/wechat profile 03016f78-18ac-377d-9ac7-68a909d070c2` 均由 relay 成功发送，客户端 screen state 为 `open=true`，并生成截图 `xchat-v2-smoke/001_after_xchat_local.png`、`002_after_wechat_profile.png`。
- 基础能力接入收尾复查：旧路径扫描 `F:/mcplugins/LmCore/` 在六个仓库非构建产物中无命中；test-cell 全部 `locked=false`；`cell-05` 端口 `25605/38120/38121` 无监听；临时 `xchat.jar` 与 `plugins/Xchat/` 已清理。
- `F:/mcplugins/LmVIP`: `F:/mcplugins/LmBattlePass/gradlew.bat -p F:/mcplugins/LmVIP clean build --stacktrace` 通过；test-cell `cell-01` 临时部署 `LmCore-v2 + LuckPerms-Bukkit-5.4.145 + LmVIP` 后 `/lmcore status` 包含 `LmVIP`、`available`、`registered-handles=0`，`/lmcore testdb LmVIP` 成功，`/vipadmin season start`、`/vipadmin points add`、`/vipadmin info` 成功；DB 证据为 `lmvip_seasons=1`、`lmvip_transactions=1`、`zzzderk total_points=100, vip_level=1`。
- `LmVIP` smoke 收尾：本轮 owner 已释放，临时 `LmVIP.jar/LuckPerms.jar` 已删除，`ops.json=[]` 已恢复，`lmvip_%` 测试表已删除；`cell-01` 随后被其他 owner 租用，本轮未继续触碰。
- `F:/mcplugins/LmCore-v2`: `mvn package -DskipTests` 通过；`F:/minecraft/test-cells/server-cell-1201-06` 部署新 `LmCore.jar` 后，`LmSquad` 1.20.1 / Arclight smoke 显示 `database(default): available`、`Redis event service: enabled=true, operational=true`、`LmSquad enabled`。
