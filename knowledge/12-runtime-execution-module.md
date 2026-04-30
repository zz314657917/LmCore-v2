---
title: Runtime Execution Module
type: design
repo: LmCore-v2
last_verified: 2026-04-29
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

- `Lmshop`：已完成代码级接入。购买反馈只在扣款成功、发货命令派发、订单写入 `DELIVERY_DISPATCHED` 后触发；适配器先 `validate(...)` 再 `execute(...)`，默认配置关闭，未覆盖真实 Germ 点击。
- `LMMasterLoot`：已完成代码级接入。抽奖反馈只在真实发奖和中奖记录写入后触发；默认普通 actionbar 可用，稀有全员公告关闭，未覆盖 test-cell 真实反馈 smoke。
- `LmVIP`：已完成代码级接入。反射调用 `ExecutionService`，只在充值入账、等级变化、奖励领取成功、手动权益刷新成功后触发；已补配置解析与构建验证，未覆盖运行态反馈 smoke。
- `LmBattlePass`：已完成代码级接入。领奖记录保存成功后才触发 `reward-claim`，调用顺序为 `validate(...)` 再 `execute(...)`；生成产物已包含 `softdepend: LmCore`，未覆盖运行态领奖反馈 smoke。
- `LmQuestTracker`：已完成代码级接入。Chemdah `QuestEvents.Complete.Post` 后触发任务完成反馈，适配器先 `validate(...)` 再 `execute(...)`，`LmCore` 缺失时降级 no-op；已补 `source/reason/steps` 配置解析测试，未覆盖真实 Chemdah 完成反馈 smoke。
- 下一批建议：后续业务如活动、抽奖、任务扩展仍只接“确定成功后的玩家可见反馈”；仍不建议把命令奖励或权限组发放塞进 `ExecutionService` v1。

## 验证入口

- `mvn "-Dtest=DefaultExecutionServiceTest" test`
- `mvn test`
- `mvn package`

运行态如果要验收，建议新建一个只读/显式执行诊断命令或在下游插件里做真实成交触发，不要通过 PAPI 或 GUI 预览触发 `execute(...)`。
