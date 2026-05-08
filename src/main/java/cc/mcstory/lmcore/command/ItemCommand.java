package cc.mcstory.lmcore.command;

import cc.mcstory.lmcore.api.ItemGiveResult;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

final class ItemCommand implements LmCoreSubCommand {
    private final LmCoreCommandContext context;

    ItemCommand(LmCoreCommandContext context) {
        this.context = context;
    }

    @Override
    public String name() {
        return "item";
    }

    @Override
    public void execute(CommandSender sender, String[] args) {
        if (args.length < 2 || !"give".equalsIgnoreCase(args[1])) {
            sendItemHelp(sender);
            return;
        }
        if (args.length < 4) {
            context.messages().sendPrefixed(sender, "&e用法: /lmcore item give <玩家> <mm-|ni-表达式>");
            return;
        }
        Player target = context.resolveOnlinePlayer(sender, args[2]);
        if (target == null) {
            context.messages().sendPrefixed(sender, "&c找不到在线玩家: " + args[2]);
            return;
        }
        String expression = context.joinArgs(args, 3);
        ItemGiveResult result = context.items().giveLibraryItem(target, expression);
        if (!result.isSuccess()) {
            context.messages().sendPrefixed(sender, "&c物品发放失败: " + result.getMessage());
            context.messages().send(sender, "&7- &fprovider=" + result.getProvider().key()
                    + ", expression=" + result.getExpression());
            return;
        }
        context.messages().sendPrefixed(sender, "&a物品发放完成: provider=" + result.getProvider().key()
                + ", id=" + result.getId()
                + ", amount=" + result.getRequestedAmount()
                + ", given=" + result.getGivenAmount()
                + ", dropped=" + result.getDroppedAmount());
    }

    @Override
    public List<String> tabComplete(CommandSender sender, String[] args) {
        if (args.length == 2) {
            return context.filter(Collections.singletonList("give"), args[1]);
        }
        if (args.length == 3 && "give".equalsIgnoreCase(args[1])) {
            return context.filter(context.onlinePlayerNames(), args[2]);
        }
        if (args.length == 4 && "give".equalsIgnoreCase(args[1])) {
            return context.filter(Arrays.asList("mm-", "ni-"), args[3]);
        }
        return Collections.emptyList();
    }

    private void sendItemHelp(CommandSender sender) {
        context.messages().send(sender, "&bLmCore 物品库命令:");
        context.messages().send(sender, "&7/lmcore item give <玩家> mm-SkeletonKingSword*2");
        context.messages().send(sender, "&7/lmcore item give <玩家> mm-SkeletonKingSword*{ri:1:4}");
        context.messages().send(sender, "&7/lmcore item give <玩家> ni-物品ID::{\"key\":\"value\"}*2");
    }
}
