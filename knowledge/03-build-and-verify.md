---
title: Build And Verify
type: build
repo: LmCore-v2
last_verified: 2026-04-25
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
- `waterfall-bridge/pom.xml` 也已在 `package` 阶段执行本地复制
- 当前仓库已经有 `src/test/java/`，不再是“只有编译验证”的状态

# 验证建议
- 代码改动后先跑最小相关命令，但不要把 `compile` 当作部署完成
- 涉及命令、配置、桥接、PlaceholderAPI、日志清理或本地部署时，至少跑一次 `mvn package`
- 涉及 player-state 多服协调时，先跑 `mvn -Dtest=DefaultPlayerStateSyncServiceTest,PlayerStateTransferMessagesTest test`
- 涉及 Waterfall 转服屏障时，先跑 `mvn -f waterfall-bridge/pom.xml test`
- 涉及纯工具类或格式化逻辑时，可优先跑 `mvn test`
- 涉及用户可见行为时，补一份手动验证步骤到知识库或任务记录

# 当前建议的验证顺序
1. 纯 Java 逻辑或 formatter 变更：`mvn test`
2. 插件主工程代码或资源变更：`mvn compile`
3. 需要确认本地部署、配置补齐、命令或桥接收尾时：`mvn package`
4. `package` 后检查目标插件文件是否已更新：
   - `F:/minecraft/server/paper-1.12.2/plugins/LmCore.jar`

# 手动验证重点
- `/lmcore status`：确认 `serverId / serverGroup / serverDisplayName`、AI 配置、日志清理状态，以及 Redis `enabled / operational / channel / last-error` 是否符合预期
- `/lmcore cleanlogs`：确认能手动触发清理，并且只影响 `logs/` 目录直系超期日志
- `/lmcore reload`：确认旧 `config.yml` 会补入新默认项，但不会覆盖已有值
- 如果改了 `waterfall-bridge`：确认后端服仍能正确拿到桥接返回的 `serverId` 和 `serverGroup`
- 如果改了玩家状态转服屏障：确认两端 `channel` 一致，且 Bukkit 1.12.2 下保持 20 字符以内
- 如果改了 Waterfall/BC 转服 smoke：先跑 `powershell -NoProfile -ExecutionPolicy Bypass -File "scripts/Test-WaterfallBridgeSmoke.ps1"`，再按需要跑 `scripts/Invoke-WaterfallBridgeSmoke.ps1 -Scenario success|source-timeout`

# Windows 注意事项
- PowerShell 中执行批处理优先使用 `npm.cmd` 或 `gradlew.bat` / `mvn`
- 不在同一条命令里混用 PowerShell、cmd 和 Git Bash 语法
