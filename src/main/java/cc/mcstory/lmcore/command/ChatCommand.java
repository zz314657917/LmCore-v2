package cc.mcstory.lmcore.command;

import cc.mcstory.lmcore.api.ChatPlayerChatSelftestResult;
import cc.mcstory.lmcore.api.ChatSelftestResult;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

final class ChatCommand implements LmCoreSubCommand {
    private static final List<String> ACTIONS = Collections.unmodifiableList(Arrays.asList(
            "selftest",
            "playerchat-selftest"
    ));

    private final LmCoreCommandContext context;

    ChatCommand(LmCoreCommandContext context) {
        this.context = context;
    }

    @Override
    public String name() {
        return "chat";
    }

    @Override
    public void execute(CommandSender sender, String[] args) {
        if (args.length < 2) {
            sendHelp(sender);
            return;
        }
        if ("selftest".equalsIgnoreCase(args[1])) {
            executeBukkitFallbackSelftest(sender, args);
            return;
        }
        if ("playerchat-selftest".equalsIgnoreCase(args[1])) {
            executePlayerChatSelftest(sender, args);
            return;
        }
        sendHelp(sender);
    }

    private void executeBukkitFallbackSelftest(CommandSender sender, String[] args) {
        if (args.length < 3) {
            context.messages().sendPrefixed(sender, "&e用法: /lmcore chat selftest <玩家> [message...]");
            return;
        }
        Player target = context.resolveOnlinePlayer(sender, args[2]);
        if (target == null) {
            context.messages().sendPrefixed(sender, "&c找不到在线玩家: " + args[2]);
            return;
        }
        String message = args.length > 3 ? context.joinArgs(args, 3) : "lmcore-chat-selftest";
        ChatSelftestResult result = context.chat().selftestBukkitFallback(context.plugin(), target, message);
        context.messages().sendPrefixed(sender, result.isSuccess() ? "&aChat selftest PASS" : "&cChat selftest FAIL");
        context.messages().send(sender, "&7- &fPlayerChat=" + (result.isPlayerChatAvailable() ? "available" : "missing")
                + ", bukkit-fallback=" + result.isBukkitFallbackEnabled());
        context.messages().send(sender, "&7- &fcaptured=" + result.isCaptured()
                + ", type=" + (result.getType() == null ? "none" : result.getType().name())
                + ", message=" + result.getMessage());
        if (!result.isSuccess()) {
            context.messages().send(sender, "&7- &ferror=" + result.getError());
        }
    }

    private void executePlayerChatSelftest(CommandSender sender, String[] args) {
        if (args.length < 3) {
            context.messages().sendPrefixed(sender, "&e用法: /lmcore chat playerchat-selftest <玩家> [message...]");
            return;
        }
        Player target = context.resolveOnlinePlayer(sender, args[2]);
        if (target == null) {
            context.messages().sendPrefixed(sender, "&c找不到在线玩家: " + args[2]);
            return;
        }
        String message = args.length > 3 ? context.joinArgs(args, 3) : "lmcore-playerchat-selftest";
        ChatPlayerChatSelftestResult result = context.chat().selftestPlayerChat(context.plugin(), target, message);
        context.messages().sendPrefixed(sender, result.isSuccess() ? "&aPlayerChat selftest PASS" : "&cPlayerChat selftest FAIL");
        context.messages().send(sender, "&7- &fPlayerChat=" + (result.isPlayerChatAvailable() ? "available" : "missing")
                + ", player-chat-enabled=" + result.isPlayerChatEnabled());
        context.messages().send(sender, "&7- &fchannel=" + result.isChannelCaptured()
                + ", type=CHANNEL"
                + ", name=" + result.getChannelName()
                + ", message=" + result.getChannelMessage());
        context.messages().send(sender, "&7- &ftell=" + result.isTellCaptured()
                + ", type=TELL"
                + ", target=" + result.getTellTargetName()
                + ", message=" + result.getTellMessage());
        if (!result.isSuccess()) {
            context.messages().send(sender, "&7- &ferror=" + result.getError());
        }
    }

    @Override
    public List<String> tabComplete(CommandSender sender, String[] args) {
        if (args.length == 2) {
            return context.filter(ACTIONS, args[1]);
        }
        if (args.length == 3 && ACTIONS.contains(args[1].toLowerCase(java.util.Locale.ENGLISH))) {
            return context.filter(context.onlinePlayerNames(), args[2]);
        }
        return Collections.emptyList();
    }

    private void sendHelp(CommandSender sender) {
        context.messages().send(sender, "&bLmCore Chat 命令:");
        context.messages().send(sender, "&7/lmcore chat selftest <玩家> [message...]");
        context.messages().send(sender, "&7/lmcore chat playerchat-selftest <玩家> [message...]");
        context.messages().send(sender, "&8Chat selftest 会临时注册捕获器并触发 Bukkit fallback 聊天事件。");
    }
}
