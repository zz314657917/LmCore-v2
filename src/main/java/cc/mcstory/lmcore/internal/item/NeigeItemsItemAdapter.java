package cc.mcstory.lmcore.internal.item;

import cc.mcstory.lmcore.api.ItemLibraryProvider;
import cc.mcstory.lmcore.api.ItemResolveResult;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.java.JavaPlugin;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Collections;
import java.util.Map;

final class NeigeItemsItemAdapter implements ItemLibraryAdapter {
    private static final String PLUGIN_NAME = "NeigeItems";
    private static final String ITEM_MANAGER_CLASS = "pers.neige.neigeitems.manager.ItemManager";

    private final JavaPlugin plugin;

    NeigeItemsItemAdapter(JavaPlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public ItemLibraryProvider provider() {
        return ItemLibraryProvider.NEIGE_ITEMS;
    }

    @Override
    public ItemResolveResult resolve(Player player, ParsedItemLibraryExpression expression) {
        Plugin neigeItems = Bukkit.getPluginManager().getPlugin(PLUGIN_NAME);
        if (neigeItems == null || !neigeItems.isEnabled()) {
            return failure(expression, "NeigeItems plugin is missing or disabled");
        }
        try {
            ClassLoader classLoader = neigeItems.getClass().getClassLoader();
            Class<?> itemManagerClass = Class.forName(ITEM_MANAGER_CLASS, true, classLoader);
            Field instanceField = itemManagerClass.getField("INSTANCE");
            Object itemManager = instanceField.get(null);

            Boolean exists = (Boolean) itemManagerClass.getMethod("hasItem", String.class).invoke(itemManager, expression.getId());
            if (exists == null || !exists.booleanValue()) {
                return failure(expression, "NeigeItems item not found: " + expression.getId());
            }

            ItemStack item = expression.getRawParams().length() == 0
                    ? getItemStackWithMap(itemManagerClass, itemManager, expression.getId(), player)
                    : getItemStackWithRawParams(itemManagerClass, itemManager, expression.getId(), player, expression.getRawParams());
            if (ItemStackSupport.isEmpty(item)) {
                return failure(expression, "NeigeItems returned empty item: " + expression.getId());
            }
            return ItemResolveResult.success(
                    provider(),
                    expression.getId(),
                    expression.getAmount(),
                    ItemStackSupport.split(item, expression.getAmount())
            );
        } catch (Exception exception) {
            logDebug("NeigeItems item resolve failed for " + expression.getId() + ": " + rootMessage(exception));
            return failure(expression, "NeigeItems item API incompatible: " + rootMessage(exception));
        } catch (LinkageError error) {
            logDebug("NeigeItems item resolve linkage failed for " + expression.getId() + ": " + rootMessage(error));
            return failure(expression, "NeigeItems item API incompatible: " + rootMessage(error));
        }
    }

    private ItemStack getItemStackWithMap(Class<?> itemManagerClass, Object itemManager, String id, Player player) throws Exception {
        Method method = itemManagerClass.getMethod("getItemStack", String.class, OfflinePlayer.class, Map.class);
        return (ItemStack) method.invoke(itemManager, id, player, Collections.emptyMap());
    }

    private ItemStack getItemStackWithRawParams(Class<?> itemManagerClass, Object itemManager, String id, Player player, String rawParams) throws Exception {
        Method method = itemManagerClass.getMethod("getItemStack", String.class, OfflinePlayer.class, String.class);
        return (ItemStack) method.invoke(itemManager, id, player, rawParams);
    }

    private ItemResolveResult failure(ParsedItemLibraryExpression expression, String message) {
        return ItemResolveResult.failure(provider(), expression.getId(), expression.getAmount(), message);
    }

    private void logDebug(String message) {
        if (plugin != null) {
            plugin.getLogger().fine(message);
        }
    }

    private String rootMessage(Throwable throwable) {
        Throwable current = throwable;
        while (current.getCause() != null) {
            current = current.getCause();
        }
        return current.getMessage() == null ? current.getClass().getSimpleName() : current.getMessage();
    }
}
