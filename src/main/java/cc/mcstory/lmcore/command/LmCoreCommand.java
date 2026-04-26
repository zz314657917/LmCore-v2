package cc.mcstory.lmcore.command;

import cc.mcstory.lmcore.api.AiResponse;
import cc.mcstory.lmcore.api.AiService;
import cc.mcstory.lmcore.api.ChatService;
import cc.mcstory.lmcore.api.CompatService;
import cc.mcstory.lmcore.api.DatabaseRegistryService;
import cc.mcstory.lmcore.api.DatabaseService;
import cc.mcstory.lmcore.api.DiagnosticsService;
import cc.mcstory.lmcore.api.EconomyService;
import cc.mcstory.lmcore.api.MessageService;
import cc.mcstory.lmcore.api.PlaceholderService;
import cc.mcstory.lmcore.api.PlayerDirectoryService;
import cc.mcstory.lmcore.api.PlayerCurrencyService;
import cc.mcstory.lmcore.api.PlayerStateSyncService;
import cc.mcstory.lmcore.api.RedisEventService;
import cc.mcstory.lmcore.api.ReloadResult;
import cc.mcstory.lmcore.api.SchedulerService;
import cc.mcstory.lmcore.api.ServerIdentityService;
import cc.mcstory.lmcore.internal.CoreLifecycle;
import cc.mcstory.lmcore.internal.DatabaseStatusFormatter;
import cc.mcstory.lmcore.internal.LmCoreStatusFormatter;
import cc.mcstory.lmcore.internal.logs.DefaultLogCleanupService;
import cc.mcstory.lmcore.internal.logs.LogCleanupRunResult;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;

public final class LmCoreCommand implements TabExecutor {
    private final JavaPlugin plugin;
    private final CoreLifecycle lifecycle;
    private final ServerIdentityService serverIdentity;
    private final PlayerDirectoryService playerDirectory;
    private final DatabaseRegistryService databases;
    private final PlayerStateSyncService playerStates;
    private final RedisEventService redis;
    private final AiService ai;
    private final ChatService chat;
    private final PlayerCurrencyService playerCurrency;
    private final EconomyService economy;
    private final PlaceholderService placeholders;
    private final CompatService compat;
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
                         RedisEventService redis,
                         AiService ai,
                         ChatService chat,
                         PlayerCurrencyService playerCurrency,
                         EconomyService economy,
                         PlaceholderService placeholders,
                         CompatService compat,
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
        this.redis = redis;
        this.ai = ai;
        this.chat = chat;
        this.playerCurrency = playerCurrency;
        this.economy = economy;
        this.placeholders = placeholders;
        this.compat = compat;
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
            return filter(Arrays.asList("status", "deps", "reload", "cleanlogs", "testdb", "testai", "help"), args[0]);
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
                logCleanup.statusLines()));
        for (String line : LmCoreStatusFormatter.lines(sections)) {
            messages.send(sender, line);
        }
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
