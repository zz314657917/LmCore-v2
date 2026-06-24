package cc.mcstory.lmcore.internal.item;

import cc.mcstory.lmcore.api.ItemLibraryProvider;
import cc.mcstory.lmcore.api.ItemResolveResult;
import org.bukkit.Bukkit;
import org.bukkit.Server;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.PluginManager;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.lang.reflect.Field;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.logging.Logger;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public final class ExternalItemAdapterLinkageErrorTest {
    @Before
    public void setUp() throws Exception {
        resetBukkitServer();
    }

    @After
    public void tearDown() throws Exception {
        resetBukkitServer();
    }

    @Test
    public void neigeItemsLinkageErrorReturnsApiIncompatibleFailure() {
        setBukkitPlugin(plugin("NeigeItems"));

        ItemResolveResult result = new NeigeItemsItemAdapter(null).resolve(
                null,
                new ParsedItemLibraryExpression("ni-linkage_probe*1", ItemLibraryProvider.NEIGE_ITEMS, "linkage_probe", "", 1)
        );

        assertFalse(result.isSuccess());
        assertTrue(result.getMessage().contains("NeigeItems item API incompatible"));
        assertTrue(result.getMessage().contains("simulated neige linkage"));
    }

    @Test
    public void mythicMobsLinkageErrorReturnsApiIncompatibleFailure() {
        setBukkitPlugin(plugin("MythicMobs"));

        ItemResolveResult result = new MythicMobsItemAdapter(null).resolve(
                null,
                new ParsedItemLibraryExpression("mm-linkage_probe*1", ItemLibraryProvider.MYTHIC_MOBS, "linkage_probe", "", 1)
        );

        assertFalse(result.isSuccess());
        assertTrue(result.getMessage().contains("MythicMobs item API incompatible"));
        assertTrue(result.getMessage().contains("simulated mythic linkage"));
    }

    private void setBukkitPlugin(final Plugin plugin) {
        PluginManager pluginManager = proxy(PluginManager.class, new InvocationHandler() {
            @Override
            public Object invoke(Object proxy, Method method, Object[] args) {
                if ("getPlugin".equals(method.getName()) && args != null && args.length == 1) {
                    return plugin.getName().equals(args[0]) ? plugin : null;
                }
                return defaultValue(method.getReturnType());
            }
        });

        Server server = proxy(Server.class, new InvocationHandler() {
            @Override
            public Object invoke(Object proxy, Method method, Object[] args) {
                String name = method.getName();
                if ("getPluginManager".equals(name)) {
                    return pluginManager;
                }
                if ("getLogger".equals(name)) {
                    return Logger.getLogger("BukkitTest");
                }
                if ("getName".equals(name)) {
                    return "BukkitTest";
                }
                if ("getVersion".equals(name) || "getBukkitVersion".equals(name)) {
                    return "1.20.1-R0.1-SNAPSHOT";
                }
                return defaultValue(method.getReturnType());
            }
        });
        Bukkit.setServer(server);
    }

    private Plugin plugin(final String name) {
        return proxy(Plugin.class, new InvocationHandler() {
            @Override
            public Object invoke(Object proxy, Method method, Object[] args) {
                if ("getName".equals(method.getName())) {
                    return name;
                }
                if ("isEnabled".equals(method.getName())) {
                    return true;
                }
                return defaultValue(method.getReturnType());
            }
        });
    }

    @SuppressWarnings("unchecked")
    private <T> T proxy(Class<T> type, InvocationHandler handler) {
        return (T) Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, handler);
    }

    private Object defaultValue(Class<?> type) {
        if (!type.isPrimitive()) {
            return null;
        }
        if (Boolean.TYPE.equals(type)) {
            return false;
        }
        if (Character.TYPE.equals(type)) {
            return (char) 0;
        }
        if (Byte.TYPE.equals(type)) {
            return (byte) 0;
        }
        if (Short.TYPE.equals(type)) {
            return (short) 0;
        }
        if (Integer.TYPE.equals(type)) {
            return 0;
        }
        if (Long.TYPE.equals(type)) {
            return 0L;
        }
        if (Float.TYPE.equals(type)) {
            return 0F;
        }
        if (Double.TYPE.equals(type)) {
            return 0D;
        }
        return null;
    }

    private void resetBukkitServer() throws Exception {
        Field server = Bukkit.class.getDeclaredField("server");
        server.setAccessible(true);
        server.set(null, null);
    }
}
