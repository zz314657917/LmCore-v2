---
title: Current Task
type: task
status: proxy-transfer-runtime-smoke-passed-followups-pending
last_verified: 2026-09-05
---

# 背景

工作源分支为 `codex/lmcore-bridge-security`，2026-09-05 按用户授权将已提交安全分支和本次转服 API 配套快进合入本地 `main`。工作树继续保留未提交的 Redis/PlayerState/chat/Gson、构建配置和其他知识记录改动。PlayerWorldsPro 1.12.2 需要一个公共、签名且可确认结果的后端到代理转服能力，以支持唯一家园归属和目标服故障回退。

# 当前目标

在不破坏既有 v4 bridge 安全边界和 PlayerState 转服屏障的前提下，提供 `ProxyTransferService`，让后端请求 Waterfall/Lightfall 将指定在线玩家连接到目标服，并明确成功、探测失败、连接超时、权限拒绝和停机结果。

# 本次已完成

- 新增公共 `ProxyTransferService` / `ProxyTransferResult`，通过 `LmCoreApi.proxyTransfers()` 和 Bukkit ServicesManager 暴露。
- bridge v4 新增签名操作 `OP_TRANSFER_PLAYER=3`；请求和响应继续绑定 operation、serverId、timestamp、nonce、HMAC，并沿用防重放缓存。
- 代理验证请求后端当前确实持有玩家连接，再检查目标服存在和 `ServerInfo.canAccess(player)`，防止其他子服任意转移玩家。
- 新增 `ProxyTransferCoordinator`：目标服先 ping，默认 2 秒探测超时；发起连接后等待最多 10 秒，以目标服 `ServerConnectedEvent` 作为成功依据。
- 与 PlayerState transfer barrier 兼容：第一次 `ServerConnectEvent` 被屏障取消并准备状态时，pending route 保留，只有最终成功连接目标服才返回成功。
- 目标服已关闭、ping 失败、连接未完成、玩家掉线或 bridge 停机时返回结构化失败；协调器不主动断开玩家源服连接，也不执行自动重试。
- 后端 bridge 读取超时默认 15 秒，覆盖代理 2 秒探测 + 10 秒连接窗口；service shutdown 后拒绝新请求。
- 新增可测试的 pending route 状态边界，覆盖成功、连接超时、探测超时、玩家掉线及迟到事件不能反转最终结果。
- 新增本地 socket 签名回环测试，完整验证后端请求字段、转服签名、代理响应字段顺序、nonce 绑定和响应验签。

# 已确认事实

- 主模块 `mvn.cmd clean package` 通过，193 tests，Java 8 编译和 shaded JAR 成功。
- Waterfall bridge `mvn.cmd clean package` 通过，42 tests，Java 8 编译和代理 JAR 成功。
- 主产物：`target/lm-core-1.1.0-SNAPSHOT.jar`；代理产物：`waterfall-bridge/target/lm-core-waterfall-bridge-1.1.0-SNAPSHOT.jar`。
- `ProxyTransferService`、`DefaultProxyTransferService`、`ProxyTransferCoordinator` class major version 均为 52。
- PlayerWorldsPro 使用反射适配该 API，因此自身不需要编译或打包 LmCore 类；部署时仍需每个 Bukkit 子服安装主 LmCore JAR，代理只安装 bridge JAR。

# 待验证点

- Waterfall + 两个 CatServer 1.12.2 后端的 API 转服、启用的 PlayerState 屏障和最终连接已通过；PlayerWorldsPro `/pwp home` 到达后业务执行、真实状态数据完整性和 Lightfall 对应链路仍待验证。
- 目标服探测前已关闭时，已验证 `TARGET_UNAVAILABLE` 且源服会话保持；ping 后连接阶段失败、连接超时、连接中玩家断开及代理停机仍缺真实故障注入证据。
- 如果玩家已经收到目标服 `ServerConnectedEvent` 后目标服再崩溃，本 API 已经返回成功；之后由代理 fallback/priorities 策略处理，不承诺回到原服。
- bridge v4 和新增操作要求 Bukkit LmCore 与 Waterfall bridge 成对升级；旧版本混用会因协议版本或操作码不匹配而失败关闭。
- 跨主机 mTLS、Redis ACL/TLS、网络隔离和生产 secret 管理仍是部署增强，不在本次业务 API 内。

# 当前结论

2026-09-05 10:46 的真实 smoke 已通过：`cell-02 -> cell-03` 源服 API 返回 `OK`，代理连接目标服且目标服记录玩家登录。`ALREADY_CONNECTED`、`TARGET_NOT_FOUND`、目标端口关闭时的 `TARGET_UNAVAILABLE` 均通过。此前“bot 异常断开”归因已撤回：主要是测试脚本过早清理、probe 部署被通配符移除、后端桥接开关漏改和逐服认证配置缺失。可继续 PlayerWorldsPro 业务集成验收，尚不能据此宣称完整发布矩阵通过。

# 下一步

1. 动作 -> 复用本次 Waterfall 双服 smoke；验证 -> 同时检查源服 API 返回与目标服真实登录，不能把共享机器人 HTTP relay 成功当成目标服到达证据。
2. 动作 -> 从 A 调用 PlayerWorldsPro `/pwp home` 转到 B；验证 -> 代理日志先通过 PlayerState 屏障，再出现 B 的 `ServerConnectedEvent`，后端 API 返回 `OK`。
3. 动作 -> 补 ping 后连接前关闭 B、连接过程中断开玩家；验证 -> 得到 `CONNECT_TIMEOUT`/`CONNECT_FAILED`、`PLAYER_OFFLINE`，且不出现错误的成功响应。探测前目标服已关闭用例已通过。
4. 动作 -> 观察目标服已连接后立即崩溃；验证 -> 记录代理 fallback 行为并据此决定是否需要额外产品级提示或恢复策略，不在 API 内盲目自动重试。
5. 动作 -> 后续按用户授权推送或发布；验证 -> 不包含保留的无关脏改动，发布前补齐上述业务与故障用例。

# 验证记录

- `mvn.cmd clean package`：193 tests passed，BUILD SUCCESS。
- `mvn.cmd clean package`（`waterfall-bridge`）：42 tests passed，BUILD SUCCESS。
- `DefaultProxyTransferServiceTest`：包含禁用/弱 secret fail-closed 和签名 socket round-trip。
- `ProxyTransferCoordinatorTest`：5 tests，覆盖 listener 类必须 `public`、成功、connect timeout、player disconnect、probe timeout 与迟到事件。
- JAR 内容和 `javap -verbose`：新增关键 class 存在，class major version 52。
- `git diff --check`：无 whitespace error，仅 Git 的 LF/CRLF 转换提示。
- 真实 Waterfall + `cell-02 -> cell-03` 首次连接复现 `ProxyTransferCoordinator` 不是 `public` 导致 `ServerConnectedEvent` 反射 `IllegalAccessException` 并断开玩家；已改为 `public final`，修复后该异常不再出现。
- 最终运行 owner=`codex-proxy-api-20260905-r4`，bot=`cell-02`，目标=`cell-03`，wrapper JSON `ok=true`、`observedState=transfer-succeeded`，四项 API 结果通过；源服 10:46:48/51 返回三个边界结果，10:46:53 返回 `OK`，目标服同秒记录 `zzzderk logged in`。
- 原始日志证据：`target/proxy-transfer-smoke-20260905/{source,target,proxy}.log`；验收 hook：`target/proxy-transfer-runtime-hook.ps1`。hook 使用共享读取模式读取活动日志，等待结构化 API 结果及目标登录；不能直接使用 `File.ReadAllText` 读取 Windows 活动日志。
- wrapper 修复：识别带注释的 `server.proxy-bridge.enabled`、生成 `server-auth.secrets`、支持 probe JAR 和前后 hook；legacy test-cell 部署前持有租约，快照恢复后释放租约。`scripts/Test-WaterfallBridgeSmoke.ps1` 通过，含真实默认模板回归。
- 对照命令 `/lmcorebridge send` 缺少 `lmcorebridge.command.send.self` 权限，未当作 API 验收路径；共享 BlackBoxPro target relay 本身不验证玩家所在后端，必须配合 hook 和三端日志。
- 测试结束后 cell 租约已释放、相关端口无监听；配置已恢复无密钥模板。临时 probe 与 bridge JAR 位于 `F:/minecraft/test-cells/.codex-recovery/proxy-transfer-20260905`，可恢复。
- 复查 `cell-01..05 locked=false`，本次相关监听端口和 test-cell Java/CMD 进程均为 0；临时 probe/helper/bridge JAR 已从加载目录移除，原始 fixture 保留在恢复目录；两个后端与 bridge 配置哈希匹配无密钥模板。原有后端 LmCore JAR 按快照保留。
- 合并前 `origin/main...HEAD` 为 `0 13`；按用户明确授权，另行提交转服 API、v4 请求响应配对、签名屏障响应、listener 可见性修复和 smoke 修复，再快进本地 main。没有推送或部署生产。
- 合并候选从暂存区导出到 `target/merge-candidate-20260905/` 独立验证：主模块 189 tests、bridge 42 tests，失败/错误/跳过均为 0，两端 package 和 smoke 脚本回归通过。完整工作区先前的 193 tests 包含未纳入此次提交的 4 项测试，不能混用计数。
- 候选仍使用已提交旧 POM；打包时显式覆盖 `local.deploy.dir/file` 到候选目录下 `deployment-check/`，避免默认复制到 Paper 目录。工作区中的 `local-deploy` profile 调整和 Gson 升级保持未提交。
- 真实 smoke 验证的是完整工作区；本轮合并候选剔除了不相关聊天、Redis、Gson 等改动，桥接与 API 实现不变，但未对该精确候选再次启动真实 test-cell。
