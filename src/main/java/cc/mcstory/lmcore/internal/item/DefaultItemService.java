package cc.mcstory.lmcore.internal.item;

import cc.mcstory.lmcore.api.CompatService;
import cc.mcstory.lmcore.api.CoreItemBuilder;
import cc.mcstory.lmcore.api.ItemGiveResult;
import cc.mcstory.lmcore.api.ItemLibraryProvider;
import cc.mcstory.lmcore.api.ItemResolveResult;
import cc.mcstory.lmcore.api.ItemService;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public final class DefaultItemService implements ItemService {
    private final CompatService compat;
    private final ItemLibraryExpressionParser expressionParser;
    private final Map<ItemLibraryProvider, ItemLibraryAdapter> adapters;
    private volatile Material emptySlotMaterial;

    public DefaultItemService(CompatService compat) {
        this(null, compat);
    }

    public DefaultItemService(JavaPlugin plugin, CompatService compat) {
        this.compat = compat;
        this.expressionParser = new ItemLibraryExpressionParser();
        this.adapters = new EnumMap<ItemLibraryProvider, ItemLibraryAdapter>(ItemLibraryProvider.class);
        registerAdapter(new MythicMobsItemAdapter(plugin));
        registerAdapter(new NeigeItemsItemAdapter(plugin));
        this.emptySlotMaterial = compat.glassPaneMaterial();
    }

    public void reload(FileConfiguration config) {
        emptySlotMaterial = compat.matchMaterial(config.getString("items.default-empty-slot-material", ""), compat.glassPaneMaterial());
    }

    @Override
    public CoreItemBuilder builder(Material material) {
        return new CoreItemBuilder(material);
    }

    @Override
    public CoreItemBuilder builder(Material material, int amount) {
        return new CoreItemBuilder(material, amount);
    }

    @Override
    public CoreItemBuilder builder(Material material, int amount, short durability) {
        return new CoreItemBuilder(material, amount, durability);
    }

    @Override
    public CoreItemBuilder builder(ItemStack itemStack) {
        return new CoreItemBuilder(itemStack);
    }

    @Override
    public ItemStack emptySlot() {
        return new CoreItemBuilder(emptySlotMaterial).name(" ").build();
    }

    @Override
    public ItemStack playerHead(String playerName, String displayName, List<String> lore) {
        return compat.createPlayerHead(playerName, displayName, lore);
    }

    @Override
    public ItemStack playerHead(UUID uuid, String displayName, List<String> lore) {
        return compat.createPlayerHead(uuid, displayName, lore);
    }

    @Override
    public ItemResolveResult resolveLibraryItem(Player player, String expression) {
        if (player == null) {
            return ItemResolveResult.failure(ItemLibraryProvider.UNKNOWN, "", 0, "Target player is null");
        }
        ItemLibraryParseResult parseResult = expressionParser.parse(expression);
        if (!parseResult.isSuccess()) {
            return ItemResolveResult.failure(ItemLibraryProvider.UNKNOWN, "", 0, parseResult.getMessage());
        }
        ParsedItemLibraryExpression parsed = parseResult.getExpression();
        ItemLibraryAdapter adapter = adapters.get(parsed.getProvider());
        if (adapter == null) {
            return ItemResolveResult.failure(parsed.getProvider(), parsed.getId(), parsed.getAmount(), "Item provider is not supported");
        }
        return adapter.resolve(player, parsed);
    }

    @Override
    public ItemGiveResult giveLibraryItem(Player player, String expression) {
        if (player == null) {
            return ItemGiveResult.failure(ItemLibraryProvider.UNKNOWN, "", expression, 0, "Target player is null");
        }
        if (!isMainThread()) {
            return ItemGiveResult.failure(ItemLibraryProvider.UNKNOWN, "", expression, 0, "Library item giving must run on the Bukkit main thread");
        }

        ItemResolveResult resolveResult = resolveLibraryItem(player, expression);
        if (!resolveResult.isSuccess()) {
            return ItemGiveResult.failure(
                    resolveResult.getProvider(),
                    resolveResult.getId(),
                    expression,
                    resolveResult.getAmount(),
                    resolveResult.getMessage()
            );
        }

        List<ItemStack> items = resolveResult.getItems();
        Map<Integer, ItemStack> leftovers = player.getInventory().addItem(items.toArray(new ItemStack[items.size()]));
        int droppedAmount = 0;
        for (ItemStack leftover : leftovers.values()) {
            if (!ItemStackSupport.isEmpty(leftover)) {
                droppedAmount += leftover.getAmount();
                player.getWorld().dropItemNaturally(player.getLocation(), leftover);
            }
        }
        int givenAmount = Math.max(0, ItemStackSupport.amountOf(items) - droppedAmount);
        return ItemGiveResult.success(
                resolveResult.getProvider(),
                resolveResult.getId(),
                expression,
                resolveResult.getAmount(),
                givenAmount,
                droppedAmount,
                "ok"
        );
    }

    private void registerAdapter(ItemLibraryAdapter adapter) {
        adapters.put(adapter.provider(), adapter);
    }

    private boolean isMainThread() {
        try {
            return Bukkit.isPrimaryThread();
        } catch (IllegalStateException exception) {
            return true;
        }
    }
}
