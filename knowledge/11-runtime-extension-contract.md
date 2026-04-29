---
title: Runtime Extension Contract
type: contract
repo: LmCore-v2
last_verified: 2026-04-29
---

# Runtime 第三阶段扩展接口合同

## 目标

第三阶段的目标是把扩展边界固定下来：`LmCore` 继续负责调度、校验、错误处理和公共格式；业务插件负责理解自己的库存、幸运值、VIP 等业务语义。当前已开放一个安全的内置 `ExecutionService`，但它只覆盖玩家可见反馈类动作，不开放任意命令执行。

## 只读变量扩展

- 自定义变量继续通过 `ExpressionService.registerProvider(...)` 注册。
- provider 必须只读，不允许扣款、发物品、写数据库、发命令或修改世界。
- 变量命名建议使用业务前缀，例如：
  - `lmshop.stock`
  - `lmloot.luck`
  - `lmvip.level`
- provider 抛出的第三方异常必须被 runtime 包装为失败结果，不能向 GUI/PAPI 渲染链路抛出并打断主流程。

## 显式动作扩展

- 自定义动作如果后续开放，必须是显式 action provider，不允许塞进 `{...}` 表达式。
- 每次 `validate` / `execute` 都必须携带：
  - `source`
  - `reason`
  - `traceId`
- `validate` 只能做可执行性检查，不产生副作用。
- `execute` 只能在业务插件明确成交、领奖或管理员确认后调用。
- 执行结果必须包含 `success`、`message`、原始输入、步骤结果和失败原因。

## 内置安全执行能力

`ExecutionService` v1 支持：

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

这些动作仍必须通过 `ExecutionService.execute(...)` 显式调用；`validate(...)` 只检查和渲染，不产生副作用。`delay` 只接受毫秒表达式并通过 Bukkit scheduler 计划后续步骤，不阻塞线程，不执行命令。

## 默认不开放的能力

第三阶段设计继续明确以下能力不作为默认 `RewardService` / `ActionService` / `ExecutionService` v1 能力：

- 任意控制台命令
- OP 包裹执行
- 强制玩家执行命令或聊天
- 踢出玩家
- 跨服传送
- 任意 JavaScript
- `setBlock`
- `dropItem`
- 未限定的权限组写入
- 未限定的经验/等级修改

命令、权限组、经验如果后续确实需要，应按独立显式 reward type 做合同、实现和验收。例如 `reward:permission-group`、`reward:experience`，每类都要有 validate 无副作用、execute 可追踪、失败可解释的测试矩阵。

## 下游接入边界

- GUI、PAPI、预览文本、任务条件说明只能调用 `ExpressionService` / `RuleService`。
- 商城成交扣款优先调用 `CostService.charge(...)`。
- 抽奖、任务、通行证等奖励优先调用 `RewardService.grant(...)`。
- 成交提示、开奖提示、任务完成反馈、全服公告等玩家可见动作优先调用 `ExecutionService.execute(...)`。
- 订单、限购、库存、claimed、购买 token 等业务真相仍归业务插件自己的数据库或状态服务维护，不迁入 PlayerState V2。

## 验收要求

开放任何新 provider 前至少覆盖：

- provider 注册和注销不会影响 LmCore 启停。
- provider 缺依赖时返回明确失败，不禁用 LmCore。
- `validate` 不产生副作用。
- `execute` 必须有 `source / reason / traceId`。
- GUI/PAPI 渲染路径无法触发 `execute`。
- `/lmcore status` 或 diagnostics 能看见扩展状态或最后错误。
