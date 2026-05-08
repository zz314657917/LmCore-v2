package cc.mcstory.lmcore.command;

import cc.mcstory.lmcore.api.ExpressionContext;
import cc.mcstory.lmcore.api.ExpressionResult;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

final class RuntimeCommand implements LmCoreSubCommand {
    private final LmCoreCommandContext context;

    RuntimeCommand(LmCoreCommandContext context) {
        this.context = context;
    }

    @Override
    public String name() {
        return "runtime";
    }

    @Override
    public void execute(CommandSender sender, String[] args) {
        if (args.length < 2 || !"eval".equalsIgnoreCase(args[1])) {
            sendRuntimeHelp(sender);
            return;
        }
        if (args.length < 4) {
            context.messages().sendPrefixed(sender, "&e用法: /lmcore runtime eval <玩家> <表达式>");
            return;
        }
        Player target = context.resolveOnlinePlayer(sender, args[2]);
        if (target == null) {
            context.messages().sendPrefixed(sender, "&c找不到在线玩家: " + args[2]);
            return;
        }
        String expression = context.joinArgs(args, 3);
        ExpressionContext expressionContext = ExpressionContext.builder()
                .player(target)
                .value("level", target.getLevel())
                .build();
        ExpressionResult result = context.expressions().evaluate(expressionContext, expression);
        if (!result.isSuccess()) {
            context.messages().sendPrefixed(sender, "&c表达式计算失败: " + result.getMessage());
            context.messages().send(sender, "&7- &foriginal=" + result.getOriginalInput());
            return;
        }
        context.messages().sendPrefixed(sender, "&a表达式计算完成。");
        context.messages().send(sender, "&7- &foriginal=" + result.getOriginalInput());
        context.messages().send(sender, "&7- &fvalue=" + result.getValue());
    }

    @Override
    public List<String> tabComplete(CommandSender sender, String[] args) {
        if (args.length == 2) {
            return context.filter(Collections.singletonList("eval"), args[1]);
        }
        if (args.length == 3 && "eval".equalsIgnoreCase(args[1])) {
            return context.filter(context.onlinePlayerNames(), args[2]);
        }
        if (args.length == 4 && "eval".equalsIgnoreCase(args[1])) {
            return context.filter(Arrays.asList("{formula:100+level*20}", "{weight:100:10:20:10}", "{balance:vault}"), args[3]);
        }
        return Collections.emptyList();
    }

    private void sendRuntimeHelp(CommandSender sender) {
        context.messages().send(sender, "&bLmCore Runtime 命令:");
        context.messages().send(sender, "&7/lmcore runtime eval <玩家> {formula:100+level*20}");
        context.messages().send(sender, "&7/lmcore runtime eval <玩家> {weight:100:10:20:10}");
        context.messages().send(sender, "&7/lmcore runtime eval <玩家> {balance:vault}");
        context.messages().send(sender, "&8Runtime 命令只做只读计算，不执行扣款、发奖或命令。");
    }
}
