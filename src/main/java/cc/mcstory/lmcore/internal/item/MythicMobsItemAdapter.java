package cc.mcstory.lmcore.internal.item;

import cc.mcstory.lmcore.api.ItemLibraryProvider;
import cc.mcstory.lmcore.api.ItemResolveResult;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.java.JavaPlugin;

import java.lang.reflect.Method;
import java.util.Optional;

final class MythicMobsItemAdapter implements ItemLibraryAdapter {
    private static final String PLUGIN_NAME = "MythicMobs";
    private static final String API_CLASS = "io.lumine.xikage.mythicmobs.MythicMobs";

    private final JavaPlugin plugin;

    MythicMobsItemAdapter(JavaPlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public ItemLibraryProvider provider() {
        return ItemLibraryProvider.MYTHIC_MOBS;
    }

    @Override
    public ItemResolveResult resolve(Player player, ParsedItemLibraryExpression expression) {
        Plugin mythicMobs = Bukkit.getPluginManager().getPlugin(PLUGIN_NAME);
        if (mythicMobs == null || !mythicMobs.isEnabled()) {
            return failure(expression, "MythicMobs plugin is missing or disabled");
        }
        try {
            ClassLoader classLoader = mythicMobs.getClass().getClassLoader();
            Class<?> mythicMobsClass = Class.forName(API_CLASS, true, classLoader);
            Object mythicMobsInstance = mythicMobsClass.getMethod("inst").invoke(null);
            Object itemManager = mythicMobsClass.getMethod("getItemManager").invoke(mythicMobsInstance);

            Object optionalItem = itemManager.getClass().getMethod("getItem", String.class).invoke(itemManager, expression.getId());
            Object mythicItem = unwrapOptional(optionalItem);
            if (mythicItem == null) {
                return failure(expression, "MythicMobs item not found: " + expression.getId());
            }

            ItemStack item = generateItemStack(mythicMobsClass, mythicItem, itemManager, expression.getId(), expression.getAmount());
            if (ItemStackSupport.isEmpty(item)) {
                return failure(expression, "MythicMobs returned empty item: " + expression.getId());
            }
            return ItemResolveResult.success(
                    provider(),
                    expression.getId(),
                    expression.getAmount(),
                    ItemStackSupport.split(item, expression.getAmount())
            );
        } catch (Exception exception) {
            logDebug("MythicMobs item resolve failed for " + expression.getId() + ": " + rootMessage(exception));
            return failure(expression, "MythicMobs item API incompatible: " + rootMessage(exception));
        } catch (LinkageError error) {
            logDebug("MythicMobs item resolve linkage failed for " + expression.getId() + ": " + rootMessage(error));
            return failure(expression, "MythicMobs item API incompatible: " + rootMessage(error));
        }
    }

    private ItemStack generateItemStack(Class<?> mythicMobsClass, Object mythicItem, Object itemManager, String id, int amount) throws Exception {
        try {
            Method generate = mythicItem.getClass().getMethod("generateItemStack", int.class);
            ItemStack item = toBukkitItemStack(mythicMobsClass, generate.invoke(mythicItem, amount));
            if (item != null) {
                return item;
            }
        } catch (Exception exception) {
            logDebug("MythicMobs generateItemStack failed for " + id + ", falling back to ItemManager#getItemStack: " + rootMessage(exception));
        } catch (LinkageError error) {
            logDebug("MythicMobs generateItemStack linkage failed for " + id + ", falling back to ItemManager#getItemStack: " + error.getClass().getSimpleName());
        }
        Method getItemStack = itemManager.getClass().getMethod("getItemStack", String.class);
        ItemStack item = (ItemStack) getItemStack.invoke(itemManager, id);
        if (item != null) {
            item.setAmount(amount);
        }
        return item;
    }

    private ItemStack toBukkitItemStack(Class<?> mythicMobsClass, Object generated) throws Exception {
        if (generated == null) {
            return null;
        }
        if (generated instanceof ItemStack) {
            return (ItemStack) generated;
        }
        ClassLoader classLoader = mythicMobsClass.getClassLoader();
        Class<?> adapterClass = Class.forName("io.lumine.xikage.mythicmobs.adapters.bukkit.BukkitAdapter", true, classLoader);
        Method adapt = findBukkitAdaptMethod(adapterClass, generated.getClass());
        if (adapt == null) {
            return null;
        }
        Object converted = adapt.invoke(null, generated);
        return converted instanceof ItemStack ? (ItemStack) converted : null;
    }

    private Method findBukkitAdaptMethod(Class<?> adapterClass, Class<?> generatedType) {
        Method[] methods = adapterClass.getMethods();
        for (Method method : methods) {
            if (!"adapt".equals(method.getName()) || method.getParameterTypes().length != 1) {
                continue;
            }
            if (!ItemStack.class.isAssignableFrom(method.getReturnType())) {
                continue;
            }
            Class<?> parameterType = method.getParameterTypes()[0];
            if (parameterType.isAssignableFrom(generatedType)) {
                return method;
            }
        }
        return null;
    }

    private Object unwrapOptional(Object value) {
        if (value instanceof Optional) {
            Optional<?> optional = (Optional<?>) value;
            return optional.isPresent() ? optional.get() : null;
        }
        return value;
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
