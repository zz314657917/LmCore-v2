---
title: Project Timeline
type: timeline
repo: LmCore-v2
last_verified: 2026-04-28
---

## 2026-04-28 19:55 +08:00 - ItemService 物品库兼容 MM/NI

- 当前阶段：`ItemService` 已新增统一外部物品库表达式入口，支持 MythicMobs `mm-` 与 NeigeItems `ni-` 的解析、生成和发放。
- 本段重点：新增公共 API DTO 与 `ItemService` Java 8 default 方法；内部以 `internal/item` 解析器和软适配器隔离 MythicMobs / NeigeItems，不把两者加入 Maven 硬依赖；`/lmcore item give <玩家> <表达式>` 作为管理员测试入口。
- 已完成：支持 `mm-<id>*数量`、`mm-<id>*{ri:min:max}`、`ni-<id>::原始参数*数量`；数量上限为 `2304`；`ni-` 参数原样传给 NeigeItems；`mm-` 带 `::` 参数会明确失败；背包放不下的剩余物品自然掉落并统计 dropped。
- 关键修正：cell-10 的 MythicMobs 4.11.1 中 `MythicItem.generateItemStack(int)` 返回 `AbstractItemStack`，适配器通过反射调用 `BukkitAdapter.adapt(...)` 转成 Bukkit `ItemStack`，失败时再回退 `ItemManager#getItemStack(id)`。
- 验证记录：`mvn test` 与 `mvn package` 通过；已部署到 `server-cell-10` 后启动到 BlackBoxPro `/status ready=true`，日志显示 `MythicMobs item API: visible`、`NeigeItems item API: visible`，停服无 `Error occurred while disabling LmCore`。
- 验证阻塞：未启动 Forge 客户端/在线玩家，因此尚未做真实背包发放 E2E。
- 下一步：启动 cell-10 客户端并确认玩家在线后，执行 `/lmcore item give zzzderk mm-SkeletonKingSword*2`、`/lmcore item give zzzderk mm-SkeletonKingSword*{ri:1:4}`；NI 先确认真实 item id，再测 `ni-<id>::{"key":"value"}*2`。

## 2026-04-27 12:05 +08:00 - V2 独立仓库与首个业务试点

- 当前阶段：`LmCore-v2` 已作为独立仓库承接玩家状态跨服一致性 V2，不再在 `F:/mcplugins/LmCore` V1 内追加 V2 改动。
- 本段重点：V2 已完成 `lease_epoch` fencing、transfer intent、source prepare、target consume、Waterfall intent mode、reaper、schema 护栏、诊断命令和统一发布 smoke；`LmSkillView` 已作为首个业务插件试点接入 V2。
- 已完成：`LmCore-v2` 提交到 `d776505 记录 LmCore V2 试点替代边界`；`LmSkillView` 提交到 `bffccdd 接入 LmCore V2 玩家状态同步`。
- 关键决策：V2 可替代 V1 的范围限定为“已按接入合同完成 smoke 的试点插件”，暂不直接全量替换所有依赖 LmCore 的插件。
- 验证记录：`LmCore-v2` 已通过 `mvn package -DskipTests`；`LmSkillView` 已通过 `mvn test`；`blackboxpro-manual-session` 对 `LmSkillView` 跑通 `open` 和 `close`，`open` 返回 `ok=true / relayOk=true / botReady=true / profileHealthOk=true`，`close` 恢复 test-cell 基线 `LmCore.jar=1510548`。
- 遗留问题：`LmCore-v2` 当前是本地独立 git 仓库，未配置 remote；全量替代 V1 前还需要逐个下游插件跑接入合同、Waterfall bridge e2e 和回滚检查。
- 下一步：按 `knowledge/09-player-state-integration-contract.md` 继续选择低风险业务插件接入 V2；发布前跑 `scripts/Invoke-PlayerStateV2ReleaseSmoke.ps1 -SkipBuild -Json`；确认远端仓库策略后再 push 或迁移默认依赖。
