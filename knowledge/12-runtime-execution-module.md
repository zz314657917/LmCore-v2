---
title: Runtime Execution Module
type: design
repo: LmCore-v2
last_verified: 2026-05-01
---

# Runtime 显式执行模块

## 结论

`ExecutionService` 适合放在 `LmCore`，但只能作为“显式执行、可审计、白名单动作”的公共模块，不适合复刻 LegendCore 的任意命令执行模型。

当前 v1 已开放玩家可见且可控的动作：

- `message`
- `broadcast`
- `messageAll` / `msgAll`
- `actionBar`
- `actionBarAll` / `actionAll`
- `title`
- `titleAll`
- `sound`
- `closeInventory`
- `delay`

这些动作适合商城成交提示、抽奖开奖提示、任务完成反馈、VIP 续费提示、通行证领奖提示和活动公告复用。`delay` 只用于把后续反馈步骤通过 Bukkit scheduler 延后，不用于阻塞线程或执行命令。

## 边界

- GUI、PAPI、预览文本、任务条件说明仍只能调用 `ExpressionService` / `RuleService`。
- `ExecutionService.validate(...)` 只做表达式渲染和可执行性检查，不发送消息、不播放声音、不关闭 GUI。
- `ExecutionService.execute(...)` 必须由业务插件在成交、领奖、确认操作后显式调用。
- `[delay]` 单位是毫秒，支持表达式渲染；`execute(...)` 遇到 delay 时会返回“延迟计划已接受”，后续步骤的失败只能通过日志追踪，不能同步反映在原始返回值里。
- 每次请求必须带 `source / reason / traceId`，方便日志和订单、抽奖、任务记录串起来。
- 经济扣款继续走 `CostService.charge(...)`。
- 经济和物品奖励继续走 `RewardService.grant(...)`。

## LegendCore 风格兼容

`ExecutionStep.parse(...)` 支持一部分安全简写：

- `[message] 文本`
- `[msg] 文本`
- `[broadcast] 文本`
- `[bc] 文本`
- `[messageAll] 文本`
- `[msgAll] 文本`
- `[action] 文本`
- `[actionbar] 文本`
- `[actionAll] 文本`
- `[actionbarAll] 文本`
- `[title] 标题|副标题|fadeIn|stay|fadeOut`
- `[titleAll] 标题|副标题|fadeIn|stay|fadeOut`
- `[sound] ENTITY_PLAYER_LEVELUP:1.0:1.0`
- `[close]`
- `[delay]1000`
- `[delay]{formula:500 * 2}`

其中 `*All` 变体只遍历当前 Bukkit 在线玩家，不向控制台发消息，不做跨服广播。`delay` 会通过 Bukkit 主线程 scheduler 计划后续步骤，最大延迟由 `runtime.execution.max-delay-millis` 限制。解析到 `[console]`、`[command]`、`[op]`、`[chat]`、`[kick]`、`[kickAll]`、`[stp]`、`[stpAll]` 等动作时，不会执行；它们会成为 unsupported step，并在 validate 阶段返回明确失败。

## 为什么不默认开放命令

任意命令、控制台命令、OP 包裹、强制玩家聊天都容易绕过业务插件的权限、限购、幂等和审计边界。它们如果进入公共核心，会把 LmCore 变成所有下游插件的高风险执行后门。

后续如果确实需要命令类能力，必须另开独立合同：

- 默认关闭，配置白名单开启。
- 区分 player command、console command、proxy command。
- validate 阶段能检查权限和模板变量。
- execute 阶段强制记录 `source / reason / traceId`。
- 覆盖重复执行、失败回滚、权限缺失、依赖缺失和审计日志测试。

## 下游复用建议

- `Lmshop`：购买成功后的玩家消息、ActionBar、音效和全服公告可复用；发货命令仍留在本地 dispatcher。
- `LMMasterLoot`：抽奖开奖、保底触发、稀有奖励公告可复用。
- `LMVIP`：续费成功、等级变更、权益刷新提示可复用。
- 任务 / 通行证：任务完成、领奖、阶段升级反馈可复用。
- 活动 / 抽奖：公告、音效、标题提示可复用。

不建议下游把库存、订单、claimed、限购、发货结果等业务真相放进 `ExecutionService`；这些仍归业务插件自己的数据库或状态服务维护。

## 当前接入状态

- `Lmshop`：已完成代码级接入，并在 `cell-01` 验证命令购买成功后触发 `LMEXEC SHOP` 和 actionbar；PAPI token parse 不生成订单。真实 Germ 页面能打开并截图，但 `click_screen_at` / `move_mouse + click_mouse` 未触发 `clickDos`，Sprint 2 仍是 partial pass。
- `LMMasterLoot`：已完成代码级接入，并在 `cell-01` 验证 GUI 单抽成功后触发 `LMEXEC LOOT` 和玩家 actionbar；稀有全员公告默认关闭，本轮未临时开启。
- `LmVIP`：已完成代码级接入，并在 `cell-01` 验证充值入账和 daily 领奖成功触发反馈；重复订单和重复领取不触发二次反馈。
- `LmBattlePass`：已完成代码级接入，并在 `cell-01` 验证 GUI 首次领奖触发 `LMEXEC BP`；重复领取只返回已领取提示，不触发二次反馈。默认奖励命令中的 `%player%` 未替换属于业务模板问题，不改变 Execution 边界结论。
- `LmQuestTracker`：已完成代码级接入；`cell-01` 已验证 `/lmquesttracker validate`、打开面板和 `/lmquesttracker debug 1001` 只读路径不触发 `LMEXEC QUEST`。真实 Chemdah 完成反馈缺少可控 completion fixture，当前标记为 `BLOCKED`。
- `LmSkillView`：已在第二批接入中完成代码级接入，反馈只绑定 `SkillUpgradeManager.upgradeSkill(...)` 的真实 `SUCCESS` 分支；默认 `execution-feedback.enabled=false`。2026-05-01 已在 `cell-01` 临时开启反馈并验证 `/upgrade codex_skill3` 成功后触发 `LMEXEC SKILL skill=codex_skill3 level=2`，重复升级不触发二次反馈。
- `LmPlayerTalent`：已在 `taboolib-poc` 活动主线完成代码级接入，反馈只绑定 GUI 按钮执行成功路径；按钮不可用、支付失败和渲染路径不触发，默认 `execution-feedback.enabled=false`。2026-05-01 已在 `cell-01` 临时开启反馈并验证 GUI `upgrade` 成功后触发 `LMEXEC TALENT button=upgrade item=DIAMOND_SWORD`，无输入失败路径不触发反馈。
- `LmRandomDungeon`：只读评估认为通关、Boss 目标完成、挑战奖励领取适合后续接入；当前 Sprint 16 未提交改动覆盖同一批入口文件，本批延后。
- `Lmwiki`：只读评估认为首次图鉴解锁、成就解锁、集合完成适合后续接入；当前 PlayerState V2 未提交改动覆盖同一批入口文件，本批延后。
- 下一批建议：后续业务如活动、抽奖、任务扩展仍只接“确定成功后的玩家可见反馈”；仍不建议把命令奖励或权限组发放塞进 `ExecutionService` v1。

## 验证入口

- `mvn "-Dtest=DefaultExecutionServiceTest" test`
- `mvn test`
- `mvn package`

运行态如果要验收，建议新建一个只读/显式执行诊断命令或在下游插件里做真实成交触发，不要通过 PAPI 或 GUI 预览触发 `execute(...)`。
