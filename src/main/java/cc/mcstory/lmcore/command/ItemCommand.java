package cc.mcstory.lmcore.command;

import cc.mcstory.lmcore.api.ItemGiveResult;
import cc.mcstory.lmcore.api.ItemResolveResult;
import org.bukkit.Material;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;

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
        if (args.length < 2) {
            sendItemHelp(sender);
            return;
        }
        if ("selftest".equalsIgnoreCase(args[1])) {
            executeSelftest(sender, args);
            return;
        }
        if ("resolve".equalsIgnoreCase(args[1])) {
            executeResolve(sender, args);
            return;
        }
        if ("give-selftest".equalsIgnoreCase(args[1])) {
            executeGiveSelftest(sender, args);
            return;
        }
        if (!"give".equalsIgnoreCase(args[1])) {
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
            return context.filter(Arrays.asList("give", "give-selftest", "resolve", "selftest"), args[1]);
        }
        if (args.length == 3 && ("give".equalsIgnoreCase(args[1])
                || "give-selftest".equalsIgnoreCase(args[1])
                || "resolve".equalsIgnoreCase(args[1]))) {
            return context.filter(context.onlinePlayerNames(), args[2]);
        }
        if (args.length == 3 && "selftest".equalsIgnoreCase(args[1])) {
            return context.filter(context.onlinePlayerNames(), args[2]);
        }
        if (args.length == 4 && ("give".equalsIgnoreCase(args[1])
                || "give-selftest".equalsIgnoreCase(args[1])
                || "resolve".equalsIgnoreCase(args[1]))) {
            return context.filter(Arrays.asList("mm-", "ni-"), args[3]);
        }
        if (args.length == 4 && "selftest".equalsIgnoreCase(args[1])) {
            return context.filter(Arrays.asList("DIAMOND", "STONE", "IRON_INGOT"), args[3]);
        }
        return Collections.emptyList();
    }

    private void executeResolve(CommandSender sender, String[] args) {
        if (args.length < 4) {
            context.messages().sendPrefixed(sender, "&e用法: /lmcore item resolve <玩家> <mm-|ni-表达式>");
            return;
        }
        Player target = context.resolveOnlinePlayer(sender, args[2]);
        if (target == null) {
            context.messages().sendPrefixed(sender, "&c找不到在线玩家: " + args[2]);
            return;
        }
        String expression = context.joinArgs(args, 3);
        ItemResolveResult result = context.items().resolveLibraryItem(target, expression);
        if (!result.isSuccess()) {
            context.messages().sendPrefixed(sender, "&c物品解析失败: " + result.getMessage());
            context.messages().send(sender, "&7- &fprovider=" + result.getProvider().key()
                    + ", id=" + result.getId()
                    + ", amount=" + result.getAmount()
                    + ", expression=" + expression);
            return;
        }
        context.messages().sendPrefixed(sender, "&a物品解析完成: provider=" + result.getProvider().key()
                + ", id=" + result.getId()
                + ", amount=" + result.getAmount()
                + ", stacks=" + result.getItems().size());
    }

    private void executeGiveSelftest(CommandSender sender, String[] args) {
        if (args.length < 4) {
            context.messages().sendPrefixed(sender, "&e用法: /lmcore item give-selftest <玩家> <mm-|ni-表达式>");
            return;
        }
        Player target = context.resolveOnlinePlayer(sender, args[2]);
        if (target == null) {
            context.messages().sendPrefixed(sender, "&c找不到在线玩家: " + args[2]);
            return;
        }
        String expression = context.joinArgs(args, 3);
        Inventory inventory = target.getInventory();
        ItemResolveResult resolveResult = context.items().resolveLibraryItem(target, expression);
        if (!resolveResult.isSuccess()) {
            context.messages().sendPrefixed(sender, "&cItem give selftest FAIL: resolve failed: " + resolveResult.getMessage());
            context.messages().send(sender, "&7- &fprovider=" + resolveResult.getProvider().key()
                    + ", id=" + resolveResult.getId()
                    + ", requested=" + resolveResult.getAmount()
                    + ", expression=" + expression);
            return;
        }
        if (!canFitResolvedItems(inventory, resolveResult.getItems())) {
            context.messages().sendPrefixed(sender, "&cItem give selftest FAIL: target inventory cannot fit resolved items without dropping leftovers");
            context.messages().send(sender, "&7- &fprovider=" + resolveResult.getProvider().key()
                    + ", id=" + resolveResult.getId()
                    + ", requested=" + resolveResult.getAmount()
                    + ", expression=" + expression);
            return;
        }
        ItemStack[] beforeContents = snapshotInventory(inventory);

        ItemGiveResult giveResult = context.items().giveLibraryItem(target, expression);
        if (!giveResult.isSuccess()) {
            context.messages().sendPrefixed(sender, "&cItem give selftest FAIL: give failed: " + giveResult.getMessage());
            context.messages().send(sender, "&7- &fprovider=" + giveResult.getProvider().key()
                    + ", id=" + giveResult.getId()
                    + ", requested=" + giveResult.getRequestedAmount()
                    + ", expression=" + giveResult.getExpression());
            return;
        }

        int cleanupAmount = cleanupInventoryDelta(inventory, beforeContents, giveResult.getGivenAmount());
        refreshInventory(target);
        boolean pass = giveResult.getGivenAmount() > 0
                && giveResult.getDroppedAmount() == 0
                && cleanupAmount == giveResult.getGivenAmount();
        String summary = "provider=" + giveResult.getProvider().key()
                + ", id=" + giveResult.getId()
                + ", requested=" + giveResult.getRequestedAmount()
                + ", given=" + giveResult.getGivenAmount()
                + ", dropped=" + giveResult.getDroppedAmount()
                + ", cleanup=" + cleanupAmount
                + ", player=" + target.getName()
                + ", expression=" + expression;
        context.messages().sendPrefixed(sender, (pass ? "&aItem give selftest PASS: " : "&cItem give selftest FAIL: ") + summary);
    }

    private void executeSelftest(CommandSender sender, String[] args) {
        if (args.length < 3) {
            context.messages().sendPrefixed(sender, "&e用法: /lmcore item selftest <玩家> [material]");
            return;
        }
        Player target = context.resolveOnlinePlayer(sender, args[2]);
        if (target == null) {
            context.messages().sendPrefixed(sender, "&c找不到在线玩家: " + args[2]);
            return;
        }
        String requestedMaterial = args.length >= 4 ? args[3] : "DIAMOND";
        Material material = context.compat().matchMaterial(requestedMaterial, Material.STONE);
        if (material == null) {
            material = Material.STONE;
        }
        try {
            ItemStack sample = context.items().builder(material, 2)
                    .name("&aLmCore Item Selftest")
                    .lore("&7runtime item builder")
                    .build();
            ItemStack emptySlot = context.items().emptySlot();
            ItemStack head = context.items().playerHead(target.getUniqueId(), "&a" + target.getName(), Collections.singletonList("&7selftest"));

            if (isEmpty(sample) || sample.getAmount() != 2) {
                context.messages().sendPrefixed(sender, "&cItem selftest FAIL: builder returned empty sample");
                return;
            }
            if (isEmpty(emptySlot)) {
                context.messages().sendPrefixed(sender, "&cItem selftest FAIL: emptySlot returned empty item");
                return;
            }
            if (isEmpty(head)) {
                context.messages().sendPrefixed(sender, "&cItem selftest FAIL: playerHead returned empty item");
                return;
            }
            context.messages().sendPrefixed(sender, "&aItem selftest PASS: material=" + sample.getType().name()
                    + ", amount=" + sample.getAmount()
                    + ", emptySlot=" + emptySlot.getType().name()
                    + ", head=" + head.getType().name()
                    + ", player=" + target.getName());
        } catch (Throwable throwable) {
            context.messages().sendPrefixed(sender, "&cItem selftest FAIL: " + context.rootMessage(throwable));
        }
    }

    private boolean isEmpty(ItemStack item) {
        return item == null || item.getType() == Material.AIR || item.getAmount() <= 0;
    }

    private ItemStack[] snapshotInventory(Inventory inventory) {
        if (inventory == null) {
            return new ItemStack[0];
        }
        ItemStack[] contents = inventory.getContents();
        ItemStack[] snapshot = new ItemStack[contents.length];
        for (int i = 0; i < contents.length; i++) {
            snapshot[i] = isEmpty(contents[i]) ? null : contents[i].clone();
        }
        return snapshot;
    }

    private int cleanupInventoryDelta(Inventory inventory, ItemStack[] beforeContents, int limit) {
        if (inventory == null || limit <= 0) {
            return 0;
        }
        int cleaned = 0;
        int size = inventory.getSize();
        for (int slot = 0; slot < size && cleaned < limit; slot++) {
            ItemStack before = slot < beforeContents.length ? beforeContents[slot] : null;
            ItemStack current = inventory.getItem(slot);
            if (isEmpty(current)) {
                continue;
            }
            int delta;
            if (isEmpty(before)) {
                delta = current.getAmount();
            } else if (isSimilar(before, current)) {
                delta = Math.max(0, current.getAmount() - before.getAmount());
            } else {
                delta = current.getAmount();
            }
            int amountToRemove = Math.min(delta, limit - cleaned);
            if (amountToRemove <= 0) {
                continue;
            }
            int remainingAmount = current.getAmount() - amountToRemove;
            if (remainingAmount <= 0) {
                inventory.setItem(slot, null);
            } else {
                ItemStack clone = current.clone();
                clone.setAmount(remainingAmount);
                inventory.setItem(slot, clone);
            }
            cleaned += amountToRemove;
        }
        return cleaned;
    }

    private boolean canFitResolvedItems(Inventory inventory, List<ItemStack> items) {
        if (inventory == null || items == null) {
            return false;
        }
        ItemStack[] simulated = snapshotInventory(inventory);
        for (ItemStack item : items) {
            if (!fitIntoSnapshot(simulated, item)) {
                return false;
            }
        }
        return true;
    }

    private boolean fitIntoSnapshot(ItemStack[] contents, ItemStack item) {
        if (isEmpty(item)) {
            return true;
        }
        int remaining = item.getAmount();
        int maxStackSize = maxStackSize(item);
        for (int slot = 0; slot < contents.length && remaining > 0; slot++) {
            ItemStack current = contents[slot];
            if (isEmpty(current) || !isSimilar(current, item)) {
                continue;
            }
            int room = Math.max(0, maxStackSize(current) - current.getAmount());
            if (room <= 0) {
                continue;
            }
            int moved = Math.min(room, remaining);
            ItemStack clone = current.clone();
            clone.setAmount(current.getAmount() + moved);
            contents[slot] = clone;
            remaining -= moved;
        }
        for (int slot = 0; slot < contents.length && remaining > 0; slot++) {
            if (!isEmpty(contents[slot])) {
                continue;
            }
            int moved = Math.min(maxStackSize, remaining);
            ItemStack clone = item.clone();
            clone.setAmount(moved);
            contents[slot] = clone;
            remaining -= moved;
        }
        return remaining <= 0;
    }

    private int maxStackSize(ItemStack item) {
        if (isEmpty(item)) {
            return 64;
        }
        try {
            int maxStackSize = item.getMaxStackSize();
            return maxStackSize <= 0 ? 64 : maxStackSize;
        } catch (RuntimeException exception) {
            return 64;
        }
    }

    private boolean isSimilar(ItemStack template, ItemStack item) {
        if (isEmpty(template) || isEmpty(item)) {
            return false;
        }
        try {
            return template.isSimilar(item);
        } catch (RuntimeException exception) {
            return template.getType() == item.getType() && template.getDurability() == item.getDurability();
        }
    }

    private void refreshInventory(Player target) {
        try {
            target.updateInventory();
        } catch (Throwable ignored) {
        }
    }

    private void sendItemHelp(CommandSender sender) {
        context.messages().send(sender, "&bLmCore 物品库命令:");
        context.messages().send(sender, "&7/lmcore item selftest <玩家> [material]");
        context.messages().send(sender, "&7/lmcore item resolve <玩家> mm-SkeletonKingSword*2");
        context.messages().send(sender, "&7/lmcore item give <玩家> mm-SkeletonKingSword*2");
        context.messages().send(sender, "&7/lmcore item give-selftest <玩家> ni-物品ID::{\"key\":\"value\"}*1");
        context.messages().send(sender, "&7/lmcore item give <玩家> mm-SkeletonKingSword*{ri:1:4}");
        context.messages().send(sender, "&7/lmcore item give <玩家> ni-物品ID::{\"key\":\"value\"}*2");
    }
}
