package cc.mcstory.lmcore.command;

import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public final class LmCoreCommand implements TabExecutor {
    private final LmCoreCommandContext context;
    private final Map<String, LmCoreSubCommand> commands = new LinkedHashMap<String, LmCoreSubCommand>();

    public LmCoreCommand(LmCoreCommandContext context) {
        this.context = context;
        register(new StatusCommand(context));
        register(new RedisCommand(context));
        register(new DepsCommand(context));
        register(new ReloadCommand(context));
        register(new CleanLogsCommand(context));
        register(new PlayerStateCommand(context));
        register(new ChatCommand(context));
        register(new ItemCommand(context));
        register(new EconomyCommand(context));
        register(new RuntimeCommand(context));
        register(new DatabaseTestCommand(context));
        register(new AiTestCommand(context));
    }

    @Override
    public boolean onCommand(final CommandSender sender, Command command, String label, String[] args) {
        if (!sender.hasPermission("lmcore.admin")) {
            context.messages().sendPrefixed(sender, "&c你没有权限执行这个命令。");
            return true;
        }
        if (args.length == 0 || "help".equalsIgnoreCase(args[0])) {
            sendHelp(sender);
            return true;
        }

        LmCoreSubCommand subCommand = commands.get(args[0].toLowerCase(Locale.ENGLISH));
        if (subCommand != null) {
            subCommand.execute(sender, args);
            return true;
        }

        sendHelp(sender);
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (!sender.hasPermission("lmcore.admin")) {
            return java.util.Collections.emptyList();
        }
        if (args.length == 1) {
            List<String> names = new ArrayList<String>(commands.keySet());
            names.add("help");
            return context.filter(names, args[0]);
        }
        if (args.length >= 2) {
            LmCoreSubCommand subCommand = commands.get(args[0].toLowerCase(Locale.ENGLISH));
            if (subCommand != null) {
                return subCommand.tabComplete(sender, args);
            }
        }
        return java.util.Collections.emptyList();
    }

    private void register(LmCoreSubCommand command) {
        commands.put(command.name(), command);
    }

    private void sendHelp(CommandSender sender) {
        context.messages().send(sender, "&bLmCore &7命令:");
        context.messages().send(sender, "&7/lmcore status &f- 查看核心状态");
        context.messages().send(sender, "&7/lmcore redis selftest [topic] &f- 测试 Redis 发布/订阅链路");
        context.messages().send(sender, "&7/lmcore deps &f- 查看依赖诊断");
        context.messages().send(sender, "&7/lmcore reload &f- 重载配置");
        context.messages().send(sender, "&7/lmcore cleanlogs &f- 立即清理过期日志");
        context.messages().send(sender, "&7/lmcore playerstate status <玩家|UUID> &f- 查看玩家状态诊断");
        context.messages().send(sender, "&7/lmcore chat selftest <玩家> [message...] &f- 测试 Bukkit 聊天 fallback");
        context.messages().send(sender, "&7/lmcore chat playerchat-selftest <玩家> [message...] &f- 测试 PlayerChat 反射事件");
        context.messages().send(sender, "&7/lmcore item selftest <玩家> [material] &f- 测试 Bukkit 物品构建兼容性");
        context.messages().send(sender, "&7/lmcore item give <玩家> <mm-|ni-表达式> &f- 发放外部物品库物品");
        context.messages().send(sender, "&7/lmcore economy selftest <玩家> [currency...] &f- 只读测试经济适配");
        context.messages().send(sender, "&7/lmcore runtime eval <玩家> <表达式> &f- 只读计算 runtime 表达式");
        context.messages().send(sender, "&7/lmcore runtime selftest <玩家> &f- 测试 runtime 服务链路");
        context.messages().send(sender, "&7/lmcore playerstate transfers <玩家|UUID> [数量] &f- 查看玩家 transfer intent");
        context.messages().send(sender, "&7/lmcore playerstate reaper run &f- 手动标记过期 transfer intent");
        context.messages().send(sender, "&7/lmcore testdb [profile] &f- 测试默认库或指定库");
        context.messages().send(sender, "&7/lmcore testai <文本> &f- 测试 AI 请求");
    }
}
