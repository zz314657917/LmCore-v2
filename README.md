# LmCore

LmCore 是 Lm 系列插件的公共依赖插件，采用单 jar 双版本兼容：插件字节码目标仍为 Java 8，legacy 基线为 Spigot/Paper/CatServer 1.12.2；1.20.1 已纳入已验证运行矩阵，1.20.1 服务端运行时使用 Java 17。

> 本目录是 `LmCore-v2` 独立仓库，用于继续玩家状态跨服一致性 V2 重构；V1 仓库保留在 `F:/mcplugins/LmCore`，不要在 V1 内继续追加 V2 改动。

当前 Maven 版本仍为 `1.1.0-SNAPSHOT`，本文档对应已经落地的数据库 profile 收口实现。

## 当前提供的能力

- `serverId()` / `serverDisplayName()`：统一当前服务器标识，支持通过代理端桥接在空服时自动识别子服名
- `DatabaseService`：统一 MySQL 连接池与多 profile 管理
- `AiService`：OpenAI-compatible `/chat/completions` 请求
- `JsonService`：统一 Gson 入口
- `ChatService`：PlayerChat / Bukkit 聊天捕获适配
- `EconomyService`：Vault / PlayerPoints / PlayerCurrency 统一支付
- `PlaceholderService`：统一 PlaceholderAPI 解析
- `ItemService`：统一 Bukkit 物品构建，并通过软依赖适配 MythicMobs / NeigeItems 物品库发放
- `ExpressionService` / `RuleService` / `ActionService`：统一只读表达式、规则判断和显式动作执行边界
- `MessageService`、`PaginationService`、`FormatService`、`CompatService`

## 数据库配置模型

真实数据库连接信息只放在 `plugins/LmCore/config.yml`。

### 共享单库

```yaml
database:
  default:
    enabled: true
    host: "127.0.0.1"
    port: 3306
    database: "minecraft"
    username: "root"
    password: "<db-password>"
```

这种模式下，业务插件直接通过 `core.database("插件名")` 取连接，但如果没有专属 profile，会自动回退到默认库。

### 按插件分库

```yaml
database:
  default:
    enabled: true
    host: "127.0.0.1"
    port: 3306
    database: "minecraft"
    username: "root"
    password: "<db-password>"
  plugins:
    LmAiSupport:
      database: "lmaisupport"
    LmAuditWatch:
      database: "audit_watch"
    LmSkillView:
      database: "lmskillview"
      pool:
        maximum-pool-size: 6
```

`database.plugins.<PluginName>` 默认继承 `database.default`，只需要覆盖差异字段。

### 旧配置兼容

如果仍在使用旧版顶层写法：

```yaml
database:
  enabled: true
  host: "127.0.0.1"
  port: 3306
  database: "minecraft"
  username: "root"
  password: "<db-password>"
```

LmCore 仍会把它当作默认库加载，并在重载/状态输出里提示迁移到 `database.default.*`。

## 对外 API

```java
LmCoreService core = LmCoreApi.get();

DatabaseService defaultDb = core.database();
DatabaseService auditDb = core.database("LmAuditWatch");
String serverId = core.serverId();

String json = core.json().toJson(data);
String parsed = core.placeholders().parse(player, text);
```

约定：

- `database()` 表示默认库
- `database("PluginName")` 表示指定插件 profile
- 如果没有对应 profile，会自动回退到默认库
- `LmCore` 的 `ai.*` 只负责通用接口参数；具体业务插件的人格或 `systemPrompt` 由各插件自己维护

### 物品库 API

`ItemService` 支持构建 Bukkit 原生物品，也支持解析并发放外部物品库表达式。MythicMobs 和 NeigeItems 都是软依赖；依赖缺失、API 不兼容或物品 ID 不存在时会返回失败结果，不会禁用 LmCore。

```java
ItemService items = LmCoreApi.require(ItemService.class);

ItemGiveResult result = items.giveLibraryItem(player, "mm-SkeletonKingSword*2");
ItemGiveResult random = items.giveLibraryItem(player, "mm-SkeletonKingSword*{ri:1:4}");
ItemGiveResult neige = items.giveLibraryItem(player, "ni-item_id::{\"level\":\"1\"}*2");
```

表达式规则：
- `mm-<id>`：从 MythicMobs 生成物品，例如 `mm-SkeletonKingSword*5`
- `ni-<id>`：从 NeigeItems 生成物品，例如 `ni-example::{\"key\":\"value\"}*2`
- 数量后缀支持 `*5` 和 `*{ri:1:4}`；随机数量包含两端
- 单次最终数量最大为 `2304`
- `ni-` 的 `::` 后半段会原样传给 NeigeItems；`mm-` 不支持 `::` 参数

### Runtime 规则计算 API

`ExpressionService` 只做只读计算和文本渲染，不会扣款、发物品、执行命令或修改世界。GUI、PAPI、预览文本和条件说明只能调用表达式/规则层；真实扣款或发奖必须由业务插件显式调用 `CostService.charge(...)`、`RewardService.grant(...)` 或底层 `ActionService.execute(...)`。

```java
ExpressionService expressions = LmCoreApi.expressions();
ExpressionContext context = ExpressionContext.builder()
        .player(player)
        .value("level", 3)
        .build();

ExpressionResult price = expressions.evaluate(context, "{formula:100 + level * 20}");
ExpressionResult pick = expressions.evaluate(context, "{weight:100:10:20:10}");
ExpressionResult balance = expressions.evaluate(context, "{balance:player_currency:点券}");
```

第一版内置只读表达式：
- `formula`、`min`、`max`、`randomInt`、`randomDouble`、`weight`
- `date`、`timestamp`
- `papi`、`permission`
- `balance`、`has`

第二阶段已新增 `CostService` / `RewardService` 作为业务插件首选入口：

```java
ActionResult paid = LmCoreApi.costs().charge(context, CostRequest.of(
        "lmshop",
        "buy",
        orderTraceId,
        Collections.singletonList(CostStep.withdraw(CurrencyRef.playerPoints(), "{formula:price}"))
));

ActionResult rewarded = LmCoreApi.rewards().grant(context, RewardRequest.of(
        "lmloot",
        "draw",
        drawTraceId,
        Arrays.asList(
                RewardStep.deposit(CurrencyRef.vault(), "100"),
                RewardStep.giveItem("mm-SkeletonKingSword*1")
        )
));
```

`CostService` / `RewardService` 当前由 `ActionService` 托管执行，因此继续继承 `validate` 无副作用、`charge/grant` 必须带 `source / reason / traceId` 的边界。`ActionService` 第一版只开放明确动作：
- Vault / PlayerPoints / PlayerCurrency 消耗和发放
- `ItemService` 外部物品库奖励

第三阶段新增 `ExecutionService`，用于业务插件显式执行玩家可见动作。它可以复用表达式渲染，但只会在业务插件调用 `execute(...)` 时产生副作用；`validate(...)` 仍然只做渲染和可执行性检查。`[delay]` 只通过 Bukkit scheduler 计划后续步骤，不会 `Thread.sleep` 阻塞当前线程。

```java
ExecutionResult result = LmCoreApi.execution().execute(context, ExecutionRequest.of(
        "lmshop",
        "purchase-notice",
        orderTraceId,
        Arrays.asList(
                ExecutionStep.message("&a购买成功：{item_name}"),
                ExecutionStep.actionBar("&e余额已更新"),
                ExecutionStep.sound("ENTITY_PLAYER_LEVELUP", "1.0", "1.0")
        )
));

ExecutionStep notice = ExecutionStep.parse("[broadcast] &6全服公告：{player_name} 完成了挑战");
```

`ExecutionService` v1 支持：
- `message`、`broadcast` / `messageAll`
- `actionBar` / `actionBarAll`
- `title` / `titleAll`
- `sound`
- `closeInventory`
- `delay`，单位毫秒，支持表达式，例如 `[delay]1000` 或 `[delay]{formula:500 * 2}`
- LegendCore 风格简写解析：`[message]` / `[msg]`、`[broadcast]` / `[bc]` / `[messageAll]` / `[msgAll]`、`[action]` / `[actionbar]` / `[actionAll]` / `[actionbarAll]`、`[title]` / `[titleAll]`、`[sound]`、`[close]`、`[delay]`

`delay` 会先执行延迟前的步骤，并把后续步骤放入主线程 scheduler；原始 `ExecutionResult` 只代表“已执行的前置步骤 + 延迟计划已接受”，延迟后的失败会写日志，不能从原始返回值里同步体现。默认最大延迟由 `runtime.execution.max-delay-millis` 控制。

暂不支持命令、控制台命令、OP、强制玩家聊天、踢出、跨服传送、权限组、经验、`setBlock`、`dropItem` 或任意 JavaScript；这些能力如果后续需要，应继续作为显式 action/reward type 加策略开关并单独验收。

### 服务器标识 API

如果你的插件愿意接 `LmCore` 依赖，可以直接使用：

```java
String serverId = LmCoreApi.serverId();
String displayName = LmCoreApi.serverDisplayName();
```

或者通过 Bukkit `ServicesManager` 读取轻量接口：

```java
RegisteredServiceProvider<ServerIdentityService> registration =
        Bukkit.getServicesManager().getRegistration(ServerIdentityService.class);
if (registration != null) {
    ServerIdentityService identity = registration.getProvider();
    String serverId = identity.serverId();
}
```

### PlaceholderAPI 占位符

如果别的插件不想接 `LmCore` Maven 依赖，但支持 PlaceholderAPI，可以直接读取：

- `%lmcore_server_id%`
- `%lmcore_server_display_name%`
- `%lmcore_server_status%`

其中 `%lmcore_server_id%` 就是当前通过代理端桥接或本地 fallback 得到的统一服务器 ID。

## 代理端子服名桥接

如果不想在每个业务插件里单独维护 `server.id`，可以让所有插件统一调用：

```java
String serverId = LmCoreApi.serverId();
```

### 设计目标

- Bukkit 侧统一从 `LmCore` 读取 `serverId()`
- 无玩家在线时，仍然可以从 Waterfall / Lightfall / Bungee 兼容代理识别当前子服
- 不需要为每个业务插件单独配置子服名

### 部署方式

1. 后端服继续安装 `LmCore`
2. 代理端额外安装 `lm-core-waterfall-bridge-1.1.0-SNAPSHOT.jar`
3. 两端配置同一个至少 32 个 UTF-8 字节的 bridge secret，推荐通过环境变量或只读密钥文件提供
4. 后端服启用 `server.proxy-bridge.enabled: true`

生产环境不要把真实 bridge secret 直接提交进普通 YAML。推荐两端同时设置 `LMCORE_BRIDGE_SECRET`，或把同一个随机密钥放入受限权限的只读文件并配置 `shared-secret-file`。如果曾使用空密钥或短密钥，修复后应立即轮换现有 bridge secret。

后端服 `plugins/LmCore/config.yml` 示例：

```yaml
server:
  id: "default"
  display-name: "默认服务器"
  proxy-bridge:
    enabled: true
    host: "127.0.0.1"
    port: 19132
    shared-secret-env: "LMCORE_BRIDGE_SECRET"
    shared-secret-file: ""
    shared-secret: ""
    connect-timeout-ms: 3000
    read-timeout-ms: 3000
    refresh-interval-seconds: 60
    player-directory-cache-ttl-ms: 1000
    sync-display-name-with-proxy-id: false

player-state:
  transfer-reaper-interval-seconds: 30
  proxy-transfer-barrier:
    enabled: true
    timeout-ms: 5000
    channel: "lmcore:ps"
```

代理端 `plugins/LmCoreWaterfallBridge/config.yml` 示例：

```yaml
listener:
  host: "127.0.0.1"
  port: 19132
  shared-secret-env: "LMCORE_BRIDGE_SECRET"
  shared-secret-file: ""
  shared-secret: ""
  socket-timeout-ms: 3000

matcher:
  allow-unique-port-fallback: true
  resolve-hostnames: true

player-state-transfer-barrier:
  enabled: true
  timeout-ms: 5000
  channel: "lmcore:ps"
  fail-message: "角色数据正在保存，请稍后再试。"
```

### 匹配规则

- 优先按代理端 `servers` 里的目标地址和后端服上报的本机地址集合 + 端口匹配
- 如果主机名无法命中，但该端口在代理端配置中唯一，可回退为“唯一端口匹配”
- 如果桥接失败，`LmCore` 会继续使用本地 `server.id` 或 `server-name` 作为 fallback

### 玩家状态转服屏障

启用 `player-state-transfer-barrier` 后，代理端会在玩家从源服转到目标服前先向源服 LmCore 发送 `prepare-transfer-intent`。源服保存 dirty 状态并写入 `TRANSFER_READY` intent 后，代理才重新发起转服；目标服加载时按 `pluginKey/stateKey/transferId + lease_epoch` fencing 原子接管。超时或失败会取消本次转服并提示稍后重试，避免目标服读到旧快照或旧服迟到删除新 session。

`player-state.transfer-reaper-interval-seconds` 会定期把过期 transfer intent 标记为 `EXPIRED`，并刷新 `/lmcore status` 中的 transfer 统计；配置为 `0` 可关闭定时 reaper。

默认 plugin message channel 使用 `lmcore:ps`，同时满足 1.13+ 的命名空间格式和 Bukkit 1.12.2 的 20 字符 channel 限制。两端必须配置成同一个 channel。

业务插件接入玩家状态 V2 前先阅读 `knowledge/09-player-state-integration-contract.md`。核心约束是：只在 `ensureLoaded` 返回 `READY` 后读写 snapshot，保存失败态必须 fail-closed，不能在 Bukkit 主线程阻塞等待 `flush/release`，也不能绕过 LmCore 直接写协调表。

测试服灰度前按 `knowledge/10-player-state-v2-rollout-checklist.md` 检查 shared secret、channel、schema、`/lmcore status` 风险项和 smoke 命令。

### 转服 smoke 脚本

`scripts/Invoke-WaterfallBridgeSmoke.ps1` 用于本地 Waterfall / Lightfall / BC 转服验证，支持 `-Scenario success` 和 `-Scenario source-timeout`：

```powershell
powershell -ExecutionPolicy Bypass -File "scripts/Invoke-WaterfallBridgeSmoke.ps1" -SkipBuild -Scenario success -PlayerName Bot -TargetServer cell-03
powershell -ExecutionPolicy Bypass -File "scripts/Invoke-WaterfallBridgeSmoke.ps1" -SkipBuild -DryRun -Json -Scenario source-timeout -PlayerName Bot -TargetServer cell-03
powershell -ExecutionPolicy Bypass -File "scripts/Invoke-WaterfallBridgeSmoke.ps1" -UseTestCellBc -Scenario success -PlayerName Bot -TargetServer cell-03
```

`source-timeout` 只在 test-cell 部署阶段临时把源服 player-state channel 改为 `lmcore:noack`，让代理等待源服 ack 超时；脚本结束会按部署快照恢复临时文件，不会向生产配置开放故障注入开关。`-Json` 会输出 `ok/scenario/source/target/expectedOutcome/observedState/cleanup` 等字段，便于 bot 或 CI 读取。

### 限制

- 如果多个后端服共用同一端口，且主机名/IP 也无法区分，桥接会返回 `AMBIGUOUS`
- bridge secret 不能为空，且必须至少 32 个 UTF-8 字节；代理端配置无效时会 fail-closed，不会绑定监听端口
- 桥接监听地址不应暴露到公网；如果确需跨主机访问，必须配合主机防火墙、容器网络边界和密钥轮换策略
- `/lmcorebridge` 不绕过代理端 restricted server 访问控制；玩家自助转服同时需要 `lmcorebridge.command.send.self`、Bungee `ServerInfo.canAccess(player)` 通过，以及 `lmcorebridge.server.<serverName>`。传送其他玩家需要执行者具备 `lmcorebridge.command.send.other` 和目标服授权，且被传送玩家自己的 `ServerInfo.canAccess(player)` 必须通过。服务器列表只显示玩家可访问且有 `lmcorebridge.server.<serverName>` 的节点。

### 代理命令权限

- `lmcorebridge.command.list`：允许查看可访问服务器列表
- `lmcorebridge.command.status`：允许查看 bridge 状态
- `lmcorebridge.command.send.self`：允许玩家把自己发送到可访问服务器
- `lmcorebridge.command.send.other`：允许发送其他在线玩家到目标服务器
- `lmcorebridge.command.admin`：代理命令管理员权限；不绕过目标玩家的 `ServerInfo.canAccess(...)`
- `lmcorebridge.server.<serverName>`：允许玩家通过 LmCoreBridge 访问指定服务器

## 管理命令

```text
/lmcore status
/lmcore deps
/lmcore reload
/lmcore cleanlogs
/lmcore playerstate status <玩家|UUID>
/lmcore playerstate transfers <玩家|UUID> [数量]
/lmcore playerstate reaper run
/lmcore playerstate selftest <玩家|UUID> [timeoutMillis]
/lmcore redis selftest [topic]
/lmcore chat selftest <玩家> [message...]
/lmcore chat playerchat-selftest <玩家> [message...]
/lmcore economy selftest <玩家> [vault player_points player_currency:money]
/lmcore runtime eval <玩家> <表达式>
/lmcore runtime selftest <玩家>
/lmcore item selftest <玩家> [material]
/lmcore item resolve <玩家> mm-SkeletonKingSword*2
/lmcore item give <玩家> mm-SkeletonKingSword*2
/lmcore item give <玩家> mm-SkeletonKingSword*{ri:1:4}
/lmcore item give <玩家> ni-item_id::{"key":"value"}*2
/lmcore testdb
/lmcore testdb LmAuditWatch
/lmcore testai 你好
```

`playerstate status` 会异步查询每个已注册 state handle 的本地状态与数据库 session；`playerstate transfers` 会列出该玩家最近的 transfer intent；`playerstate reaper run` 只会把已超过 deadline 且仍未完成的 intent 标记为 `EXPIRED`，不会删除 session。`playerstate selftest` 会注册/复用 LmCore 内部诊断 handle，执行 ensure/save/flush/release、验证临时 marker 已持久化并清理测试行；它不会调用 `releaseAll` 释放同玩家的业务 handle。`redis selftest` 只验证 RedisEventService 的订阅/发布往返，不承载业务 payload 语义。`chat selftest` 触发 Bukkit fallback 聊天捕获诊断；`chat playerchat-selftest` 在 PlayerChat 插件存在时触发 `PlayerChannelChatEvent` 和 `PlayerChannelTellEvent` 反射事件路径。`runtime selftest` 会覆盖 Expression/Rule/Action/Cost/Reward/Execution 基础链路，其中经济与奖励只走 validate，不执行扣款或发奖；唯一可见副作用是一条安全的玩家 message。

`/lmcore status` 的玩家状态区会额外输出风险提示：SQL 超时关闭、后台队列接近满、以及最老未完成 transfer intent 的等待时间。

## 已接入插件的数据库用法

- `LmAiSupport`：使用 `core.database("LmAiSupport")`
- `LmAuditWatch`：使用 `core.database("LmAuditWatch")`
- `LmSkillView`：`storage.type=mysql` 时使用 `core.database("LmSkillView")`

`LmPlayerTalent` 和 `LMMasterLoot` 当前只接入了经济层，数据库仍由插件自身管理。

## 构建

```powershell
mvn clean package -DskipTests
mvn install -DskipTests
```

产物：

```text
target/lm-core-1.1.0-SNAPSHOT.jar
waterfall-bridge/target/lm-core-waterfall-bridge-1.1.0-SNAPSHOT.jar
```

测试服部署目标：

```text
F:/minecraft/server/paper-1.12.2/plugins/LmCore.jar
```

## 兼容说明

- 插件字节码目标：Java 8
- 运行矩阵：Bukkit/Spigot/Paper/CatServer 1.12.2；Arclight 1.20.1；Paper 1.20.1 专项 smoke
- 1.20.1 服务端运行时：Java 17
- PlaceholderAPI 为硬依赖
- PlayerChat、PlayerCurrency、Vault、PlayerPoints、MythicMobs、NeigeItems 为可选依赖
- 默认优先使用服务器现有的 `com.mysql.jdbc.Driver`，也支持 `com.mysql.cj.jdbc.Driver`
- 1.20.1 / Arclight 已覆盖 PlaceholderAPI present、配置默认值补齐、Redis pub/sub、Runtime 与 PlayerState selftest、Bukkit fallback 聊天、PlayerChat present 反射事件、PlayerCurrency present、Vault/XConomy present、PlayerPoints 临时 fixture present、ItemService 原生物品、MythicMobs 4.x 旧 API 可达、MythicMobs 5.x / NeigeItems 1.15.21 API 不兼容可诊断失败、Lightfall modern 后端转服 success/source-timeout，以及 LMMasterLoot 真实业务 handle 和 GUI 抽奖闭环。`/lmcore economy selftest` 是只读诊断，只读取 provider 可用性、余额和 `has(0)`，不会扣款或发钱；`/lmcore runtime selftest` 会验证 runtime 服务链路但只执行安全 message；`/lmcore playerstate selftest` 只写 LmCore 内部诊断表并在结束时清理 marker；`/lmcore item resolve` 只解析外部物品库表达式，不发放物品。
- NeigeItems 结论按平台区分：Paper 1.20.1 + `NeigeItems-1.21.151 + ni-ExampleItem::{}*1` 已通过真实发放 smoke，判据为 `given=1`、`dropped=0`、`cleanup=1`；Arclight 1.20.1 下 NeigeItems 1.21.x 仍是插件自身平台初始化不兼容的负向 fixture，可诊断但不写成成功支持。普通 `ni-ExampleItem*1` 不是已通过表达式。

## 补充：日志清理与配置补全

- 新增 `log-cleanup.enabled`，默认 `true`
- 新增 `log-cleanup.retention-days`，默认 `15`
- 新增 `log-cleanup.interval-hours`，默认 `24`
- 新增管理员命令 `/lmcore cleanlogs`
- 现有 `config.yml` 在插件启动和 `/lmcore reload` 时会自动补齐缺失的默认配置项，但不会覆盖你已经改过的值
