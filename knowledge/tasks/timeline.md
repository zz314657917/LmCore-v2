---
title: Project Timeline
type: timeline
repo: LmCore-v2
last_verified: 2026-04-27
---

## 2026-04-27 12:05 +08:00 - V2 独立仓库与首个业务试点

- 当前阶段：`LmCore-v2` 已作为独立仓库承接玩家状态跨服一致性 V2，不再在 `F:/mcplugins/LmCore` V1 内追加 V2 改动。
- 本段重点：V2 已完成 `lease_epoch` fencing、transfer intent、source prepare、target consume、Waterfall intent mode、reaper、schema 护栏、诊断命令和统一发布 smoke；`LmSkillView` 已作为首个业务插件试点接入 V2。
- 已完成：`LmCore-v2` 提交到 `d776505 记录 LmCore V2 试点替代边界`；`LmSkillView` 提交到 `bffccdd 接入 LmCore V2 玩家状态同步`。
- 关键决策：V2 可替代 V1 的范围限定为“已按接入合同完成 smoke 的试点插件”，暂不直接全量替换所有依赖 LmCore 的插件。
- 验证记录：`LmCore-v2` 已通过 `mvn package -DskipTests`；`LmSkillView` 已通过 `mvn test`；`blackboxpro-manual-session` 对 `LmSkillView` 跑通 `open` 和 `close`，`open` 返回 `ok=true / relayOk=true / botReady=true / profileHealthOk=true`，`close` 恢复 test-cell 基线 `LmCore.jar=1510548`。
- 遗留问题：`LmCore-v2` 当前是本地独立 git 仓库，未配置 remote；全量替代 V1 前还需要逐个下游插件跑接入合同、Waterfall bridge e2e 和回滚检查。
- 下一步：按 `knowledge/09-player-state-integration-contract.md` 继续选择低风险业务插件接入 V2；发布前跑 `scripts/Invoke-PlayerStateV2ReleaseSmoke.ps1 -SkipBuild -Json`；确认远端仓库策略后再 push 或迁移默认依赖。
