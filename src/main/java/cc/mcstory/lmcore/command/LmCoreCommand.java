package cc.mcstory.lmcore.command;

import cc.mcstory.lmcore.api.AiResponse;
import cc.mcstory.lmcore.api.AiService;
import cc.mcstory.lmcore.api.ActionService;
import cc.mcstory.lmcore.api.ChatService;
import cc.mcstory.lmcore.api.CompatService;
import cc.mcstory.lmcore.api.DatabaseRegistryService;
import cc.mcstory.lmcore.api.DatabaseService;
import cc.mcstory.lmcore.api.DiagnosticsService;
import cc.mcstory.lmcore.api.EconomyService;
import cc.mcstory.lmcore.api.ExpressionContext;
import cc.mcstory.lmcore.api.ExpressionResult;
import cc.mcstory.lmcore.api.ExpressionService;
import cc.mcstory.lmcore.api.ItemGiveResult;
import cc.mcstory.lmcore.api.ItemService;
import cc.mcstory.lmcore.api.MessageService;
import cc.mcstory.lmcore.api.PlaceholderService;
import cc.mcstory.lmcore.api.PlayerDirectoryService;
import cc.mcstory.lmcore.api.PlayerCurrencyService;
import cc.mcstory.lmcore.api.PlayerStateSyncService;
import cc.mcstory.lmcore.api.RedisEventService;
import cc.mcstory.lmcore.api.ReloadResult;
import cc.mcstory.lmcore.api.RuleService;
import cc.mcstory.lmcore.api.SchedulerService;
import cc.mcstory.lmcore.api.ServerIdentityService;
import cc.mcstory.lmcore.internal.CoreLifecycle;
import cc.mcstory.lmcore.internal.DatabaseStatusFormatter;
import cc.mcstory.lmcore.internal.LmCoreStatusFormatter;
import cc.mcstory.lmcore.internal.logs.DefaultLogCleanupService;
import cc.mcstory.lmcore.internal.logs.LogCleanupRunResult;
import cc.mcstory.lmcore.internal.playerstate.PlayerStateTransferBarrierStatus;
import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;

public final class LmCoreCommand implements TabExecutor {
    private final JavaPlugin plugin;
    private final CoreLifecycle lifecycle;
    private final ServerIdentityService serverIdentity;
    private final PlayerDirectoryService playerDirectory;
    private final DatabaseRegistryService databases;
    private final PlayerStateSyncService playerStates;
    private final PlayerStateTransferBarrierStatus playerStateTransferBarrier;
    private final RedisEventService redis;
    private final AiService ai;
    private final ChatService chat;
    private final PlayerCurrencyService playerCurrency;
    private final EconomyService economy;
    private final ExpressionService expressions;
    private final RuleService rules;
    private final ActionService actions;
    private final PlaceholderService placeholders;
    private final CompatService compat;
    private final ItemService items;
    private final MessageService messages;
    private final SchedulerService scheduler;
    private final DiagnosticsService diagnostics;
    private final DefaultLogCleanupService logCleanup;

    public LmCoreCommand(JavaPlugin plugin,
                         CoreLifecycle lifecycle,
                         ServerIdentityService serverIdentity,
                         PlayerDirectoryService playerDirectory,
                         DatabaseRegistryService databases,
                         PlayerStateSyncService playerStates,
                         PlayerStateTransferBarrierStatus playerStateTransferBarrier,
                         RedisEventService redis,
                         AiService ai,
                         ChatService chat,
                         PlayerCurrencyService playerCurrency,
                         EconomyService economy,
                         ExpressionService expressions,
                         RuleService rules,
                         ActionService actions,
                         PlaceholderService placeholders,
                         CompatService compat,
                         ItemService items,
                         MessageService messages,
                         SchedulerService scheduler,
                         DiagnosticsService diagnostics,
                         DefaultLogCleanupService logCleanup) {
        this.plugin = plugin;
        this.lifecycle = lifecycle;
        this.serverIdentity = serverIdentity;
        this.playerDirectory = playerDirectory;
        this.databases = databases;
        this.playerStates = playerStates;
        this.playerStateTransferBarrier = playerStateTransferBarrier;
        this.redis = redis;
        this.ai = ai;
        this.chat = chat;
        this.playerCurrency = playerCurrency;
        this.economy = economy;
        this.expressions = expressions;
        this.rules = rules;
        this.actions = actions;
        this.placeholders = placeholders;
        this.compat = compat;
        this.items = items;
        this.messages = messages;
        this.scheduler = scheduler;
        this.diagnostics = diagnostics;
        this.logCleanup = logCleanup;
    }

    @Override
    public boolean onCommand(final CommandSender sender, Command command, String label, String[] args) {
        if (!sender.hasPermission("lmcore.admin")) {
            messages.sendPrefixed(sender, "&c你没有权限执行这个命令。");
            return true;
        }
        if (args.length == 0 || "help".equalsIgnoreCase(args[0])) {
            sendHelp(sender);
            return true;
        }

        String sub = args[0].toLowerCase(Locale.ENGLISH);
        if ("status".equals(sub)) {
            sendStatus(sender);
            return true;
        }
        if ("deps".equals(sub)) {
            for (String line : diagnostics.collect()) {
                messages.send(sender, "&7- &f" + line);
            }
            return true;
        }
        if ("reload".equals(sub)) {
            ReloadResult result = lifecycle.reload();
            messages.sendPrefixed(sender, result.isSuccess() ? "&a重载完成。" : "&e重载完成，但存在失败项。");
            for (String line : result.getMessages()) {
                messages.send(sender, "&7- &f" + line);
            }
            return true;
        }
        if ("cleanlogs".equals(sub)) {
            runCleanLogs(sender);
            return true;
        }
        if ("playerstate".equals(sub)) {
            runPlayerStateCommand(sender, args);
            return true;
        }
        if ("item".equals(sub)) {
            runItemCommand(sender, args);
            return true;
        }
        if ("runtime".equals(sub)) {
            runRuntimeCommand(sender, args);
            return true;
        }
        if ("testdb".equals(sub)) {
            runDatabaseTest(sender, args);
            return true;
        }
        if ("testai".equals(sub)) {
            runAiTest(sender, args);
            return true;
        }

        sendHelp(sender);
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (!sender.hasPermission("lmcore.admin")) {
            return Collections.emptyList();
        }
        if (args.length == 1) {
            return filter(Arrays.asList("status", "deps", "reload", "cleanlogs", "playerstate", "item", "runtime", "testdb", "testai", "help"), args[0]);
        }
        if (args.length == 2 && "runtime".equalsIgnoreCase(args[0])) {
            return filter(Collections.singletonList("eval"), args[1]);
        }
        if (args.length == 3 && "runtime".equalsIgnoreCase(args[0]) && "eval".equalsIgnoreCase(args[1])) {
            return filter(onlinePlayerNames(), args[2]);
        }
        if (args.length == 4 && "runtime".equalsIgnoreCase(args[0]) && "eval".equalsIgnoreCase(args[1])) {
            return filter(Arrays.asList("{formula:100+level*20}", "{weight:100:10:20:10}", "{balance:vault}"), args[3]);
        }
        if (args.length == 2 && "item".equalsIgnoreCase(args[0])) {
            return filter(Collections.singletonList("give"), args[1]);
        }
        if (args.length == 3 && "item".equalsIgnoreCase(args[0]) && "give".equalsIgnoreCase(args[1])) {
            return filter(onlinePlayerNames(), args[2]);
        }
        if (args.length == 4 && "item".equalsIgnoreCase(args[0]) && "give".equalsIgnoreCase(args[1])) {
            return filter(Arrays.asList("mm-", "ni-"), args[3]);
        }
        if (args.length == 2 && "playerstate".equalsIgnoreCase(args[0])) {
            return filter(Arrays.asList("status", "transfers", "reaper", "schema"), args[1]);
        }
        if (args.length == 3 && "playerstate".equalsIgnoreCase(args[0]) && "reaper".equalsIgnoreCase(args[1])) {
            return filter(Collections.singletonList("run"), args[2]);
        }
        if (args.length == 3 && "playerstate".equalsIgnoreCase(args[0])
                && ("status".equalsIgnoreCase(args[1]) || "transfers".equalsIgnoreCase(args[1]))) {
            return filter(onlinePlayerNames(), args[2]);
        }
        if (args.length == 2 && "testdb".equalsIgnoreCase(args[0])) {
            return filter(databases.configuredProfiles(), args[1]);
        }
        return Collections.emptyList();
    }

    private void sendHelp(CommandSender sender) {
        messages.send(sender, "&bLmCore &7命令:");
        messages.send(sender, "&7/lmcore status &f- 查看核心状态");
        messages.send(sender, "&7/lmcore deps &f- 查看依赖诊断");
        messages.send(sender, "&7/lmcore reload &f- 重载配置");
        messages.send(sender, "&7/lmcore cleanlogs &f- 立即清理过期日志");
        messages.send(sender, "&7/lmcore playerstate status <玩家|UUID> &f- 查看玩家状态诊断");
        messages.send(sender, "&7/lmcore item give <玩家> <mm-|ni-表达式> &f- 发放外部物品库物品");
        messages.send(sender, "&7/lmcore runtime eval <玩家> <表达式> &f- 只读计算 runtime 表达式");
        messages.send(sender, "&7/lmcore playerstate transfers <玩家|UUID> [数量] &f- 查看玩家 transfer intent");
        messages.send(sender, "&7/lmcore playerstate reaper run &f- 手动标记过期 transfer intent");
        messages.send(sender, "&7/lmcore testdb [profile] &f- 测试默认库或指定库");
        messages.send(sender, "&7/lmcore testai <文本> &f- 测试 AI 请求");
    }

    private void sendStatus(CommandSender sender) {
        List<LmCoreStatusFormatter.Section> sections = new ArrayList<LmCoreStatusFormatter.Section>();
        sections.add(LmCoreStatusFormatter.section(
                "服务器标识",
                "当前服唯一标识，用于跨服识别",
                Arrays.asList(
                        "当前服务器: " + serverIdentity.serverId() + " / " + serverIdentity.serverGroup() + " / " + serverIdentity.serverDisplayName(),
                        "详细状态: " + serverIdentity.statusMessage()
                )));
        sections.add(LmCoreStatusFormatter.section(
                "玩家目录",
                "在线玩家查询来源，本服或跨服桥接",
                Arrays.asList(
                        "状态结论: " + StatusConclusionFormatter.playerDirectoryConclusion(playerDirectory.statusMessage()),
                        "详细状态: " + playerDirectory.statusMessage())));
        sections.add(LmCoreStatusFormatter.section(
                "Redis 事件总线",
                "跨服发布/订阅基础服务",
                Arrays.asList(
                        "状态结论: " + StatusConclusionFormatter.redisConclusion(redis.enabled(), redis.operational(), redis.statusMessage()),
                        "详细状态: " + redis.statusMessage(),
                        "已注册 topic: " + (redis.topics().isEmpty() ? "-" : joinValues(redis.topics()))
                )));
        sections.add(LmCoreStatusFormatter.section(
                "玩家状态同步",
                "多服玩家状态会话、revision 与 flush 框架",
                playerStates.statusLines()));
        sections.add(LmCoreStatusFormatter.section(
                "玩家状态转服屏障",
                "Waterfall 转服前的 source prepare 与代理确认屏障",
                playerStateTransferBarrierLines()));
        sections.add(LmCoreStatusFormatter.section(
                "数据库",
                "默认库和按插件拆分的连接状态",
                DatabaseStatusFormatter.lines(databases)));
        sections.add(LmCoreStatusFormatter.section(
                "AI 服务",
                "AI 请求开关与模型配置",
                Arrays.asList("详细状态: " + ai.statusMessage())));
        sections.add(LmCoreStatusFormatter.section(
                "聊天捕获",
                "PlayerChat 与 Bukkit 聊天事件接入状态",
                Arrays.asList("详细状态: " + chat.statusMessage())));
        sections.add(LmCoreStatusFormatter.section(
                "PlayerCurrency",
                "第三方货币插件接入状态",
                Arrays.asList("详细状态: " + playerCurrency.statusMessage())));
        sections.add(LmCoreStatusFormatter.section(
                "Economy",
                "统一经济入口与可用提供者",
                Arrays.asList("详细状态: " + economy.statusMessage())));
        sections.add(LmCoreStatusFormatter.section(
                "Runtime",
                "只读表达式、规则判断与显式动作执行边界",
                Arrays.asList(
                        "表达式: " + expressions.statusMessage(),
                        "规则: " + rules.statusMessage(),
                        "动作: " + actions.statusMessage()
                )));
        sections.add(LmCoreStatusFormatter.section(
                "PlaceholderAPI",
                "占位符解析能力是否可用",
                Arrays.asList("详细状态: " + placeholders.statusMessage())));
        sections.add(LmCoreStatusFormatter.section(
                "兼容层",
                "当前 Bukkit 版本与兼容模式",
                Arrays.asList("详细状态: " + compat.statusMessage())));
        sections.add(LmCoreStatusFormatter.section(
                "日志清理",
                "服务端 logs 目录过期日志自动清理",
                logCleanupLines()));
        for (String line : LmCoreStatusFormatter.lines(sections)) {
            messages.send(sender, line);
        }
    }

    private List<String> playerStateTransferBarrierLines() {
        if (playerStateTransferBarrier == null) {
            return Collections.singletonList("详细状态: unavailable");
        }
        return playerStateTransferBarrier.statusLines();
    }

    private List<String> logCleanupLines() {
        if (logCleanup == null) {
            return Collections.singletonList("详细状态: unavailable");
        }
        return logCleanup.statusLines();
    }

    private void runCleanLogs(final CommandSender sender) {
        DefaultLogCleanupService.TriggerResult triggerResult = logCleanup.runManualCleanup(new Consumer<LogCleanupRunResult>() {
            @Override
            public void accept(final LogCleanupRunResult result) {
                scheduler.runSync(plugin, new Runnable() {
                    @Override
                    public void run() {
                        if (result.isSkipped()) {
                            messages.sendPrefixed(sender, "&e日志清理已跳过。");
                        } else if (result.isSuccess()) {
                            messages.sendPrefixed(sender, "&a日志清理完成。");
                        } else {
                            messages.sendPrefixed(sender, "&e日志清理完成，但存在异常。");
                        }
                        messages.send(sender, "&7- &f" + result.summary());
                    }
                });
            }
        });
        if (triggerResult == DefaultLogCleanupService.TriggerResult.DISABLED) {
            messages.sendPrefixed(sender, "&e日志清理已关闭。");
            return;
        }
        if (triggerResult == DefaultLogCleanupService.TriggerResult.BUSY) {
            messages.sendPrefixed(sender, "&e日志清理任务正在执行中。");
            return;
        }
        messages.sendPrefixed(sender, "&7已开始清理 logs 目录中的过期日志...");
    }

    private void runItemCommand(CommandSender sender, String[] args) {
        if (args.length < 2 || !"give".equalsIgnoreCase(args[1])) {
            sendItemHelp(sender);
            return;
        }
        if (args.length < 4) {
            messages.sendPrefixed(sender, "&e用法: /lmcore item give <玩家> <mm-|ni-表达式>");
            return;
        }
        Player target = resolveOnlinePlayer(sender, args[2]);
        if (target == null) {
            messages.sendPrefixed(sender, "&c找不到在线玩家: " + args[2]);
            return;
        }
        String expression = joinArgs(args, 3);
        ItemGiveResult result = items.giveLibraryItem(target, expression);
        if (!result.isSuccess()) {
            messages.sendPrefixed(sender, "&c物品发放失败: " + result.getMessage());
            messages.send(sender, "&7- &fprovider=" + result.getProvider().key()
                    + ", expression=" + result.getExpression());
            return;
        }
        messages.sendPrefixed(sender, "&a物品发放完成: provider=" + result.getProvider().key()
                + ", id=" + result.getId()
                + ", amount=" + result.getRequestedAmount()
                + ", given=" + result.getGivenAmount()
                + ", dropped=" + result.getDroppedAmount());
    }

    private void sendItemHelp(CommandSender sender) {
        messages.send(sender, "&bLmCore 物品库命令:");
        messages.send(sender, "&7/lmcore item give <玩家> mm-SkeletonKingSword*2");
        messages.send(sender, "&7/lmcore item give <玩家> mm-SkeletonKingSword*{ri:1:4}");
        messages.send(sender, "&7/lmcore item give <玩家> ni-物品ID::{\"key\":\"value\"}*2");
    }

    private void runRuntimeCommand(CommandSender sender, String[] args) {
        if (args.length < 2 || !"eval".equalsIgnoreCase(args[1])) {
            sendRuntimeHelp(sender);
            return;
        }
        if (args.length < 4) {
            messages.sendPrefixed(sender, "&e用法: /lmcore runtime eval <玩家> <表达式>");
            return;
        }
        Player target = resolveOnlinePlayer(sender, args[2]);
        if (target == null) {
            messages.sendPrefixed(sender, "&c找不到在线玩家: " + args[2]);
            return;
        }
        String expression = joinArgs(args, 3);
        ExpressionContext context = ExpressionContext.builder()
                .player(target)
                .value("level", target.getLevel())
                .build();
        ExpressionResult result = expressions.evaluate(context, expression);
        if (!result.isSuccess()) {
            messages.sendPrefixed(sender, "&c表达式计算失败: " + result.getMessage());
            messages.send(sender, "&7- &foriginal=" + result.getOriginalInput());
            return;
        }
        messages.sendPrefixed(sender, "&a表达式计算完成。");
        messages.send(sender, "&7- &foriginal=" + result.getOriginalInput());
        messages.send(sender, "&7- &fvalue=" + result.getValue());
    }

    private void sendRuntimeHelp(CommandSender sender) {
        messages.send(sender, "&bLmCore Runtime 命令:");
        messages.send(sender, "&7/lmcore runtime eval <玩家> {formula:100+level*20}");
        messages.send(sender, "&7/lmcore runtime eval <玩家> {weight:100:10:20:10}");
        messages.send(sender, "&7/lmcore runtime eval <玩家> {balance:vault}");
        messages.send(sender, "&8Runtime 命令只做只读计算，不执行扣款、发奖或命令。");
    }

    private void runPlayerStateCommand(final CommandSender sender, String[] args) {
        if (args.length < 2) {
            sendPlayerStateHelp(sender);
            return;
        }
        String action = args[1].toLowerCase(Locale.ENGLISH);
        if ("status".equals(action)) {
            if (args.length < 3) {
                messages.sendPrefixed(sender, "&e用法: /lmcore playerstate status <玩家|UUID>");
                return;
            }
            final UUID playerId = resolvePlayerId(args[2]);
            if (playerId == null) {
                messages.sendPrefixed(sender, "&c找不到在线玩家，或 UUID 格式不正确。");
                return;
            }
            messages.sendPrefixed(sender, "&7正在查询玩家状态...");
            scheduler.runAsync(plugin, new Runnable() {
                @Override
                public void run() {
                    final List<String> lines;
                    try {
                        lines = playerStates.playerStatusLines(playerId);
                    } catch (Exception exception) {
                        sendPlayerStateAsyncError(sender, exception);
                        return;
                    }
                    sendPlayerStateAsyncLines(sender, "&b玩家状态诊断 &7(" + playerId + ")", lines);
                }
            });
            return;
        }
        if ("transfers".equals(action)) {
            if (args.length < 3) {
                messages.sendPrefixed(sender, "&e用法: /lmcore playerstate transfers <玩家|UUID> [数量]");
                return;
            }
            final UUID playerId = resolvePlayerId(args[2]);
            if (playerId == null) {
                messages.sendPrefixed(sender, "&c找不到在线玩家，或 UUID 格式不正确。");
                return;
            }
            final int limit = args.length >= 4 ? parsePositiveInt(args[3], 10) : 10;
            messages.sendPrefixed(sender, "&7正在查询玩家 transfer intent...");
            scheduler.runAsync(plugin, new Runnable() {
                @Override
                public void run() {
                    final List<String> lines;
                    try {
                        lines = playerStates.playerTransferLines(playerId, limit);
                    } catch (Exception exception) {
                        sendPlayerStateAsyncError(sender, exception);
                        return;
                    }
                    sendPlayerStateAsyncLines(sender, "&b玩家 transfer intent &7(" + playerId + ")", lines);
                }
            });
            return;
        }
        if ("reaper".equals(action) && args.length >= 3 && "run".equalsIgnoreCase(args[2])) {
            messages.sendPrefixed(sender, "&7正在执行 player-state transfer reaper...");
            scheduler.runAsync(plugin, new Runnable() {
                @Override
                public void run() {
                    final int expired;
                    try {
                        expired = playerStates.runTransferReaper();
                    } catch (Exception exception) {
                        sendPlayerStateAsyncError(sender, exception);
                        return;
                    }
                    scheduler.runSync(plugin, new Runnable() {
                        @Override
                        public void run() {
                            messages.sendPrefixed(sender, "&a已标记 " + expired + " 个过期 transfer intent。");
                        }
                    });
                }
            });
            return;
        }
        if ("schema".equals(action)) {
            messages.sendPrefixed(sender, "&7正在检查 player-state schema...");
            scheduler.runAsync(plugin, new Runnable() {
                @Override
                public void run() {
                    final List<String> lines;
                    try {
                        lines = playerStates.schemaLines();
                    } catch (Exception exception) {
                        sendPlayerStateAsyncError(sender, exception);
                        return;
                    }
                    sendPlayerStateAsyncLines(sender, "&b玩家状态 schema", lines);
                }
            });
            return;
        }
        sendPlayerStateHelp(sender);
    }

    private void sendPlayerStateHelp(CommandSender sender) {
        messages.send(sender, "&bLmCore 玩家状态命令:");
        messages.send(sender, "&7/lmcore playerstate status <玩家|UUID> &f- 查看本地与数据库 session");
        messages.send(sender, "&7/lmcore playerstate transfers <玩家|UUID> [数量] &f- 查看最近 transfer intent");
        messages.send(sender, "&7/lmcore playerstate reaper run &f- 手动标记过期 transfer intent");
        messages.send(sender, "&7/lmcore playerstate schema &f- 只读检查玩家状态协调表 schema");
    }

    private void sendPlayerStateAsyncLines(final CommandSender sender, final String title, final List<String> lines) {
        scheduler.runSync(plugin, new Runnable() {
            @Override
            public void run() {
                messages.send(sender, title);
                for (String line : lines) {
                    messages.send(sender, "&7- &f" + line);
                }
            }
        });
    }

    private void sendPlayerStateAsyncError(final CommandSender sender, final Exception exception) {
        scheduler.runSync(plugin, new Runnable() {
            @Override
            public void run() {
                messages.sendPrefixed(sender, "&c玩家状态诊断失败: " + rootMessage(exception));
            }
        });
    }

    private void runDatabaseTest(CommandSender sender, String[] args) {
        String profileName = args.length >= 2 ? args[1].trim() : "";
        String target = profileName.length() == 0 ? "default" : profileName;
        DatabaseService database = profileName.length() == 0 ? databases.database() : databases.database(profileName);
        boolean ok = database.testConnection();
        if (ok) {
            messages.sendPrefixed(sender, "&a数据库连接测试成功。 &7(profile=" + target + ")");
            messages.send(sender, "&7- &f" + database.statusMessage());
            return;
        }
        messages.sendPrefixed(sender, "&c数据库连接测试失败或未启用。 &7(profile=" + target + ")");
        messages.send(sender, "&7- &f" + database.statusMessage());
    }

    private void runAiTest(final CommandSender sender, String[] args) {
        if (!ai.isEnabled()) {
            messages.sendPrefixed(sender, "&cAI 服务未启用。");
            return;
        }
        String prompt = args.length <= 1 ? "你好" : joinArgs(args, 1);
        messages.sendPrefixed(sender, "&7正在请求 AI...");
        CompletableFuture<AiResponse> future = ai.chatAsync(prompt);
        future.whenComplete(new java.util.function.BiConsumer<AiResponse, Throwable>() {
            @Override
            public void accept(final AiResponse response, final Throwable throwable) {
                scheduler.runSync(plugin, new Runnable() {
                    @Override
                    public void run() {
                        if (throwable != null) {
                            messages.sendPrefixed(sender, "&cAI 请求失败: " + rootMessage(throwable));
                            return;
                        }
                        List<String> lines = AiTestResultFormatter.lines(response);
                        if (lines.isEmpty()) {
                            messages.sendPrefixed(sender, "&eAI 已响应，但没有可显示的结果。");
                            return;
                        }
                        messages.sendPrefixed(sender, lines.get(0));
                        for (int i = 1; i < lines.size(); i++) {
                            messages.send(sender, lines.get(i));
                        }
                    }
                });
            }
        });
    }

    private String joinArgs(String[] args, int start) {
        StringBuilder builder = new StringBuilder();
        for (int i = start; i < args.length; i++) {
            if (builder.length() > 0) {
                builder.append(' ');
            }
            builder.append(args[i]);
        }
        return builder.toString();
    }

    private String joinValues(List<String> values) {
        StringBuilder builder = new StringBuilder();
        for (String value : values) {
            if (builder.length() > 0) {
                builder.append(", ");
            }
            builder.append(value);
        }
        return builder.toString();
    }

    private Player resolveOnlinePlayer(CommandSender sender, String value) {
        if (value == null || value.trim().isEmpty()) {
            return null;
        }
        String target = value.trim();
        if (sender instanceof Player) {
            Player player = (Player) sender;
            if (target.equalsIgnoreCase(player.getName()) || target.equalsIgnoreCase(player.getUniqueId().toString())) {
                return player;
            }
        }
        try {
            Player exact = Bukkit.getPlayerExact(target);
            if (exact != null) {
                return exact;
            }
        } catch (RuntimeException ignored) {
        }
        try {
            UUID uuid = UUID.fromString(target);
            return Bukkit.getPlayer(uuid);
        } catch (IllegalArgumentException exception) {
            return null;
        } catch (RuntimeException exception) {
            return null;
        }
    }

    private UUID resolvePlayerId(String value) {
        if (value == null || value.trim().isEmpty()) {
            return null;
        }
        try {
            return UUID.fromString(value.trim());
        } catch (IllegalArgumentException ignored) {
        }
        try {
            Player player = Bukkit.getPlayerExact(value.trim());
            return player == null ? null : player.getUniqueId();
        } catch (RuntimeException exception) {
            return null;
        }
    }

    private int parsePositiveInt(String value, int fallback) {
        try {
            int parsed = Integer.parseInt(value);
            return parsed > 0 ? parsed : fallback;
        } catch (NumberFormatException exception) {
            return fallback;
        }
    }

    private List<String> onlinePlayerNames() {
        List<String> names = new ArrayList<String>();
        for (Player player : Bukkit.getOnlinePlayers()) {
            names.add(player.getName());
        }
        return names;
    }

    private String rootMessage(Throwable throwable) {
        Throwable current = throwable;
        while (current.getCause() != null) {
            current = current.getCause();
        }
        return current.getMessage() == null ? current.getClass().getSimpleName() : current.getMessage();
    }

    private List<String> filter(List<String> values, String prefix) {
        String lower = prefix == null ? "" : prefix.toLowerCase(Locale.ENGLISH);
        List<String> result = new ArrayList<String>();
        for (String value : values) {
            if (value.toLowerCase(Locale.ENGLISH).startsWith(lower)) {
                result.add(value);
            }
        }
        return result;
    }
}
