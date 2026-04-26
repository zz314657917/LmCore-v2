package cc.mcstory.lmcore.internal.playercurrency;

import cc.mcstory.lmcore.api.PlayerCurrencyService;
import org.bukkit.Bukkit;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.java.JavaPlugin;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;

public final class DefaultPlayerCurrencyService implements PlayerCurrencyService {
    private static final String API_CLASS = "cn.handyplus.currency.api.PlayerCurrencyApi";

    private final JavaPlugin plugin;
    private volatile boolean enabled = true;
    private volatile String defaultSource = "LmCore";
    private volatile String defaultReason = "LmCore";
    private volatile Method lookMethod;
    private volatile Method giveMethod;
    private volatile Method takeMethod;
    private volatile Method setMethod;
    private volatile Method findAllTypeMethod;
    private volatile Method getDescMethod;
    private volatile String statusMessage = "not initialized";

    public DefaultPlayerCurrencyService(JavaPlugin plugin) {
        this.plugin = plugin;
    }

    public synchronized void reload(FileConfiguration config) {
        enabled = config.getBoolean("player-currency.enabled", true);
        defaultSource = config.getString("player-currency.default-source", "LmCore");
        defaultReason = config.getString("player-currency.default-reason", "LmCore");
        resolve();
    }

    @Override
    public boolean isEnabled() {
        return enabled;
    }

    @Override
    public boolean isAvailable() {
        return enabled && lookMethod != null && isPluginEnabled();
    }

    @Override
    public long getBalance(UUID playerId, String currencyType) {
        if (!isAvailable() || playerId == null || !validCurrency(currencyType)) {
            return 0L;
        }
        try {
            Object value = lookMethod.invoke(null, playerId, currencyType);
            return value instanceof Number ? ((Number) value).longValue() : 0L;
        } catch (Exception e) {
            plugin.getLogger().warning("PlayerCurrency 查询失败: " + e.getMessage());
            return 0L;
        }
    }

    @Override
    public boolean has(UUID playerId, String currencyType, long amount) {
        if (amount <= 0L) {
            return true;
        }
        return getBalance(playerId, currencyType) >= amount;
    }

    @Override
    public boolean give(UUID playerId, String currencyType, long amount, String source, String reason) {
        return invokeChange(giveMethod, playerId, currencyType, amount, source, reason, false);
    }

    @Override
    public boolean take(UUID playerId, String currencyType, long amount, String source, String reason) {
        return invokeChange(takeMethod, playerId, currencyType, amount, source, reason, false);
    }

    @Override
    public boolean set(UUID playerId, String currencyType, long amount, String source, String reason) {
        if (amount < 0L) {
            return false;
        }
        return invokeChange(setMethod, playerId, currencyType, amount, source, reason, true);
    }

    @Override
    public List<String> findTypes() {
        if (!isAvailable() || findAllTypeMethod == null) {
            return Collections.emptyList();
        }
        try {
            Object value = findAllTypeMethod.invoke(null);
            if (!(value instanceof List)) {
                return Collections.emptyList();
            }
            List<?> raw = (List<?>) value;
            List<String> result = new ArrayList<String>();
            for (Object item : raw) {
                if (item != null) {
                    result.add(String.valueOf(item));
                }
            }
            return result;
        } catch (Exception e) {
            plugin.getLogger().warning("PlayerCurrency 类型列表查询失败: " + e.getMessage());
            return Collections.emptyList();
        }
    }

    @Override
    public String getDescription(String currencyType) {
        if (!isAvailable() || getDescMethod == null || !validCurrency(currencyType)) {
            return "";
        }
        try {
            Object value = getDescMethod.invoke(null, currencyType);
            return value == null ? "" : String.valueOf(value);
        } catch (Exception e) {
            plugin.getLogger().warning("PlayerCurrency 描述查询失败: " + e.getMessage());
            return "";
        }
    }

    @Override
    public String statusMessage() {
        return statusMessage;
    }

    private boolean invokeChange(Method method, UUID playerId, String currencyType, long amount, String source, String reason, boolean allowZero) {
        if (!isAvailable() || method == null || playerId == null || !validCurrency(currencyType) || amount < 0L || (!allowZero && amount == 0L)) {
            return false;
        }
        try {
            Object value = method.invoke(null, playerId, currencyType, Long.valueOf(amount), valueOrDefault(source, defaultSource), valueOrDefault(reason, defaultReason));
            return value instanceof Boolean ? (Boolean) value : true;
        } catch (Exception e) {
            plugin.getLogger().warning("PlayerCurrency 操作失败: " + e.getMessage());
            return false;
        }
    }

    private void resolve() {
        lookMethod = null;
        giveMethod = null;
        takeMethod = null;
        setMethod = null;
        findAllTypeMethod = null;
        getDescMethod = null;

        if (!enabled) {
            statusMessage = "disabled by config";
            return;
        }
        if (!isPluginEnabled()) {
            statusMessage = "plugin missing or disabled";
            return;
        }
        try {
            Class<?> api = Class.forName(API_CLASS);
            lookMethod = api.getMethod("look", UUID.class, String.class);
            giveMethod = api.getMethod("give", UUID.class, String.class, Long.class, String.class, String.class);
            takeMethod = api.getMethod("take", UUID.class, String.class, Long.class, String.class, String.class);
            setMethod = api.getMethod("set", UUID.class, String.class, Long.class, String.class, String.class);
            findAllTypeMethod = api.getMethod("findAllType");
            getDescMethod = api.getMethod("getDesc", String.class);
            statusMessage = "available, api=" + API_CLASS;
        } catch (Exception e) {
            statusMessage = "api incompatible: " + e.getMessage();
        }
    }

    private boolean isPluginEnabled() {
        Plugin playerCurrency = Bukkit.getPluginManager().getPlugin("PlayerCurrency");
        return playerCurrency != null && playerCurrency.isEnabled();
    }

    private boolean validCurrency(String currencyType) {
        return currencyType != null && currencyType.trim().length() > 0;
    }

    private String valueOrDefault(String value, String fallback) {
        return value == null || value.trim().length() == 0 ? fallback : value;
    }
}
