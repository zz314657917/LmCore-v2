package cc.mcstory.lmcore.internal.item;

import org.bukkit.Material;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

final class ItemStackSupport {
    private ItemStackSupport() {
    }

    static boolean isEmpty(ItemStack item) {
        return item == null || item.getType() == Material.AIR || item.getAmount() <= 0;
    }

    static List<ItemStack> split(ItemStack source, int amount) {
        List<ItemStack> items = new ArrayList<ItemStack>();
        if (isEmpty(source) || amount <= 0) {
            return items;
        }
        int maxStackSize = source.getMaxStackSize();
        if (maxStackSize <= 0) {
            maxStackSize = 64;
        }
        int remaining = amount;
        while (remaining > 0) {
            int nextAmount = Math.min(maxStackSize, remaining);
            ItemStack clone = source.clone();
            clone.setAmount(nextAmount);
            items.add(clone);
            remaining -= nextAmount;
        }
        return items;
    }

    static int amountOf(Collection<ItemStack> items) {
        if (items == null || items.isEmpty()) {
            return 0;
        }
        int amount = 0;
        for (ItemStack item : items) {
            if (!isEmpty(item)) {
                amount += item.getAmount();
            }
        }
        return amount;
    }
}
