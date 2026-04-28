package cc.mcstory.lmcore.api;

import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public final class ItemResolveResult {
    private final boolean success;
    private final ItemLibraryProvider provider;
    private final String id;
    private final int amount;
    private final List<ItemStack> items;
    private final String message;

    private ItemResolveResult(boolean success,
                              ItemLibraryProvider provider,
                              String id,
                              int amount,
                              List<ItemStack> items,
                              String message) {
        this.success = success;
        this.provider = provider == null ? ItemLibraryProvider.UNKNOWN : provider;
        this.id = id == null ? "" : id;
        this.amount = amount;
        this.items = Collections.unmodifiableList(items == null
                ? Collections.<ItemStack>emptyList()
                : new ArrayList<ItemStack>(items));
        this.message = message == null ? "" : message;
    }

    public static ItemResolveResult success(ItemLibraryProvider provider, String id, int amount, List<ItemStack> items) {
        return new ItemResolveResult(true, provider, id, amount, items, "ok");
    }

    public static ItemResolveResult failure(ItemLibraryProvider provider, String id, int amount, String message) {
        return new ItemResolveResult(false, provider, id, amount, Collections.<ItemStack>emptyList(), message);
    }

    public boolean isSuccess() {
        return success;
    }

    public ItemLibraryProvider getProvider() {
        return provider;
    }

    public String getId() {
        return id;
    }

    public int getAmount() {
        return amount;
    }

    public List<ItemStack> getItems() {
        return items;
    }

    public String getMessage() {
        return message;
    }
}
