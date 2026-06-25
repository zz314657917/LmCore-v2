package cc.mcstory.lmcore.internal.economy;

import cc.mcstory.lmcore.api.CurrencyRef;
import cc.mcstory.lmcore.api.EconomyResult;
import cc.mcstory.lmcore.api.EconomyService;
import cc.mcstory.lmcore.api.PlayerCurrencyService;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.RegisteredServiceProvider;
import org.bukkit.plugin.java.JavaPlugin;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public final class DefaultEconomyService implements EconomyService {
    private final JavaPlugin plugin;
    private final PlayerCurrencyService playerCurrency;
    private final Map<String, CurrencyRef> aliases = new LinkedHashMap<String, CurrencyRef>();
    private volatile boolean enabled = true;
    private volatile CurrencyRef defaultProvider = CurrencyRef.vault();

    public DefaultEconomyService(JavaPlugin plugin, PlayerCurrencyService playerCurrency) {
        this.plugin = plugin;
        this.playerCurrency = playerCurrency;
    }

    public void reload(FileConfiguration config) {
        enabled = config.getBoolean("economy.enabled", true);
        defaultProvider = CurrencyRef.parse(config.getString("economy.default-provider", "vault"));
        aliases.clear();
        ConfigurationSection section = config.getConfigurationSection("economy.aliases");
        if (section != null) {
            for (String key : section.getKeys(false)) {
                aliases.put(normalize(key), CurrencyRef.parse(section.getString(key)));
            }
        }
        putDefaultAlias("money", CurrencyRef.vault());
        putDefaultAlias("vault", CurrencyRef.vault());
        putDefaultAlias("economy", CurrencyRef.vault());
        putDefaultAlias("points", CurrencyRef.playerPoints());
        putDefaultAlias("playerpoints", CurrencyRef.playerPoints());
        putDefaultAlias("player_points", CurrencyRef.playerPoints());
        putDefaultAlias("pc", CurrencyRef.playerCurrency(""));
        putDefaultAlias("playercurrency", CurrencyRef.playerCurrency(""));
        putDefaultAlias("player_currency", CurrencyRef.playerCurrency(""));
    }

    @Override
    public boolean isAvailable(CurrencyRef currency) {
        if (!enabled) {
            return false;
        }
        CurrencyRef resolved = resolve(currency);
        if (CurrencyRef.VAULT.equals(resolved.getProvider())) {
            return getVaultEconomy() != null;
        }
        if (CurrencyRef.PLAYER_POINTS.equals(resolved.getProvider())) {
            return findPlayerPointsApi() != null;
        }
        if (CurrencyRef.PLAYER_CURRENCY.equals(resolved.getProvider())) {
            return playerCurrency.isAvailable();
        }
        return false;
    }

    @Override
    public List<String> availableProviders() {
        if (!enabled) {
            return Collections.emptyList();
        }
        List<String> providers = new ArrayList<String>();
        if (getVaultEconomy() != null) {
            providers.add(CurrencyRef.VAULT);
        }
        if (findPlayerPointsApi() != null) {
            providers.add(CurrencyRef.PLAYER_POINTS);
        }
        if (playerCurrency.isAvailable()) {
            providers.add(CurrencyRef.PLAYER_CURRENCY);
        }
        return providers;
    }

    @Override
    public double getBalance(OfflinePlayer player, CurrencyRef currency) {
        CurrencyRef resolved = resolve(currency);
        if (!enabled || player == null || !isAvailable(resolved)) {
            return 0.0D;
        }
        if (CurrencyRef.VAULT.equals(resolved.getProvider())) {
            return vaultBalance(player);
        }
        if (CurrencyRef.PLAYER_POINTS.equals(resolved.getProvider())) {
            return playerPointsBalance(player);
        }
        if (CurrencyRef.PLAYER_CURRENCY.equals(resolved.getProvider())) {
            return playerCurrency.getBalance(player.getUniqueId(), resolved.getType());
        }
        return 0.0D;
    }

    @Override
    public double getBalance(UUID playerId, CurrencyRef currency) {
        return playerId == null ? 0.0D : getBalance(Bukkit.getOfflinePlayer(playerId), currency);
    }

    @Override
    public boolean has(OfflinePlayer player, CurrencyRef currency, double amount) {
        return EconomyAmounts.isPositive(amount) && getBalance(player, currency) >= amount;
    }

    @Override
    public boolean has(UUID playerId, CurrencyRef currency, double amount) {
        return EconomyAmounts.isPositive(amount) && getBalance(playerId, currency) >= amount;
    }

    @Override
    public EconomyResult withdraw(OfflinePlayer player, CurrencyRef currency, double amount, String reason) {
        return change(player, currency, amount, reason, Operation.WITHDRAW);
    }

    @Override
    public EconomyResult withdraw(UUID playerId, CurrencyRef currency, double amount, String reason) {
        return playerId == null ? failure(resolve(currency), "player uuid is null", 0.0D, 0.0D) : withdraw(Bukkit.getOfflinePlayer(playerId), currency, amount, reason);
    }

    @Override
    public EconomyResult deposit(OfflinePlayer player, CurrencyRef currency, double amount, String reason) {
        return change(player, currency, amount, reason, Operation.DEPOSIT);
    }

    @Override
    public EconomyResult deposit(UUID playerId, CurrencyRef currency, double amount, String reason) {
        return playerId == null ? failure(resolve(currency), "player uuid is null", 0.0D, 0.0D) : deposit(Bukkit.getOfflinePlayer(playerId), currency, amount, reason);
    }

    @Override
    public EconomyResult set(OfflinePlayer player, CurrencyRef currency, double amount, String reason) {
        return change(player, currency, amount, reason, Operation.SET);
    }

    @Override
    public EconomyResult set(UUID playerId, CurrencyRef currency, double amount, String reason) {
        return playerId == null ? failure(resolve(currency), "player uuid is null", 0.0D, 0.0D) : set(Bukkit.getOfflinePlayer(playerId), currency, amount, reason);
    }

    @Override
    public String format(CurrencyRef currency, double amount) {
        CurrencyRef resolved = resolve(currency);
        if (!EconomyAmounts.isSettable(amount)) {
            return "invalid";
        }
        if (CurrencyRef.VAULT.equals(resolved.getProvider())) {
            Object economy = getVaultEconomy();
            if (economy != null) {
                try {
                    Object value = economy.getClass().getMethod("format", double.class).invoke(economy, amount);
                    return value == null ? String.valueOf(amount) : String.valueOf(value);
                } catch (Exception ignored) {
                }
            }
        }
        if (isWhole(amount)) {
            return String.valueOf((long) amount);
        }
        return String.valueOf(amount);
    }

    @Override
    public String statusMessage() {
        return enabled ? "enabled, providers=" + availableProviders() : "disabled by config";
    }

    private EconomyResult change(OfflinePlayer player, CurrencyRef currency, double amount, String reason, Operation operation) {
        CurrencyRef resolved = resolve(currency);
        if (!enabled) {
            return failure(resolved, "economy service disabled", 0.0D, 0.0D);
        }
        if (player == null || player.getUniqueId() == null) {
            return failure(resolved, "player is null", 0.0D, 0.0D);
        }
        if (!validAmount(amount, operation)) {
            return failure(resolved, "invalid amount", getBalance(player, resolved), getBalance(player, resolved));
        }
        double before = getBalance(player, resolved);
        boolean ok;
        if (CurrencyRef.VAULT.equals(resolved.getProvider())) {
            ok = changeVault(player, amount, operation);
        } else if (CurrencyRef.PLAYER_POINTS.equals(resolved.getProvider())) {
            ok = changePlayerPoints(player, amount, operation);
        } else if (CurrencyRef.PLAYER_CURRENCY.equals(resolved.getProvider())) {
            ok = changePlayerCurrency(player, resolved, amount, reason, operation);
        } else {
            return failure(resolved, "unknown provider", before, before);
        }
        double after = getBalance(player, resolved);
        return ok
                ? EconomyResult.success(resolved.key(), "success", before, after)
                : EconomyResult.failure(resolved.key(), "operation failed", before, after);
    }

    private boolean changeVault(OfflinePlayer player, double amount, Operation operation) {
        Object economy = getVaultEconomy();
        if (economy == null) {
            return false;
        }
        try {
            if (operation == Operation.SET) {
                double current = vaultBalance(player);
                double diff = amount - current;
                if (diff == 0.0D) {
                    return true;
                }
                return invokeVaultChange(economy, player, diff > 0.0D ? "depositPlayer" : "withdrawPlayer", Math.abs(diff));
            }
            return invokeVaultChange(economy, player, operation == Operation.DEPOSIT ? "depositPlayer" : "withdrawPlayer", amount);
        } catch (Exception e) {
            plugin.getLogger().warning("Vault economy operation failed: " + e.getMessage());
            return false;
        }
    }

    private boolean invokeVaultChange(Object economy, OfflinePlayer player, String methodName, double amount) throws Exception {
        Object response = economy.getClass().getMethod(methodName, OfflinePlayer.class, double.class).invoke(economy, player, amount);
        Object success = response.getClass().getMethod("transactionSuccess").invoke(response);
        return success instanceof Boolean && (Boolean) success;
    }

    private double vaultBalance(OfflinePlayer player) {
        Object economy = getVaultEconomy();
        if (economy == null || player == null) {
            return 0.0D;
        }
        try {
            Object value = economy.getClass().getMethod("getBalance", OfflinePlayer.class).invoke(economy, player);
            return value instanceof Number ? ((Number) value).doubleValue() : 0.0D;
        } catch (Exception e) {
            return 0.0D;
        }
    }

    private Object getVaultEconomy() {
        if (!Bukkit.getPluginManager().isPluginEnabled("Vault")) {
            return null;
        }
        try {
            Class<?> economyClass = Class.forName("net.milkbowl.vault.economy.Economy");
            @SuppressWarnings("rawtypes")
            RegisteredServiceProvider registration = Bukkit.getServicesManager().getRegistration(economyClass);
            return registration == null ? null : registration.getProvider();
        } catch (Exception e) {
            return null;
        }
    }

    private double playerPointsBalance(OfflinePlayer player) {
        Object api = findPlayerPointsApi();
        if (api == null || player == null) {
            return 0.0D;
        }
        try {
            Invocation invocation = findInvocation(api, "look", player);
            if (invocation == null) {
                return 0.0D;
            }
            Object value = invocation.invoke();
            return value instanceof Number ? ((Number) value).doubleValue() : 0.0D;
        } catch (Exception e) {
            return 0.0D;
        }
    }

    private boolean changePlayerPoints(OfflinePlayer player, double amount, Operation operation) {
        if (!isWholeInt(amount)) {
            return false;
        }
        if (operation == Operation.SET) {
            double current = playerPointsBalance(player);
            double diff = amount - current;
            if (diff == 0.0D) {
                return true;
            }
            return changePlayerPoints(player, Math.abs(diff), diff > 0.0D ? Operation.DEPOSIT : Operation.WITHDRAW);
        }
        Object api = findPlayerPointsApi();
        if (api == null) {
            return false;
        }
        try {
            Invocation invocation = findInvocation(api, operation == Operation.DEPOSIT ? "give" : "take", player, Integer.valueOf((int) amount));
            if (invocation == null) {
                return false;
            }
            Object value = invocation.invoke();
            return !(value instanceof Boolean) || (Boolean) value;
        } catch (Exception e) {
            plugin.getLogger().warning("PlayerPoints operation failed: " + e.getMessage());
            return false;
        }
    }

    private Object findPlayerPointsApi() {
        Plugin pointsPlugin = Bukkit.getPluginManager().getPlugin("PlayerPoints");
        if (pointsPlugin == null || !pointsPlugin.isEnabled()) {
            return null;
        }
        try {
            Method getApi = pointsPlugin.getClass().getMethod("getAPI");
            Object api = getApi.invoke(pointsPlugin);
            if (api != null) {
                return api;
            }
        } catch (Exception ignored) {
        }
        try {
            Class<?> pluginClass = Class.forName("org.black_ixx.playerpoints.PlayerPoints");
            Method getInstance = findStaticNoArg(pluginClass, "getInstance");
            Object instance = getInstance == null ? pointsPlugin : getInstance.invoke(null);
            Method getApi = instance.getClass().getMethod("getAPI");
            Object api = getApi.invoke(instance);
            if (api != null) {
                return api;
            }
        } catch (Exception ignored) {
        }
        try {
            return Class.forName("org.black_ixx.playerpoints.PlayerPointsAPI");
        } catch (Exception ignored) {
            return null;
        }
    }

    private Invocation findInvocation(Object api, String methodName, OfflinePlayer player, Object... extra) {
        Class<?> type = api instanceof Class ? (Class<?>) api : api.getClass();
        Object target = api instanceof Class ? null : api;
        for (Method method : type.getMethods()) {
            if (!method.getName().equals(methodName)) {
                continue;
            }
            Class<?>[] params = method.getParameterTypes();
            if (params.length != 1 + extra.length) {
                continue;
            }
            Object identity = identityFor(params[0], player);
            if (identity == null) {
                continue;
            }
            Object[] args = new Object[params.length];
            args[0] = identity;
            boolean matches = true;
            for (int i = 0; i < extra.length; i++) {
                if (!isAssignable(params[i + 1], extra[i])) {
                    matches = false;
                    break;
                }
                args[i + 1] = extra[i];
            }
            if (matches) {
                return new Invocation(target, method, args);
            }
        }
        return null;
    }

    private Object identityFor(Class<?> param, OfflinePlayer player) {
        if (UUID.class.equals(param)) {
            return player.getUniqueId();
        }
        if (String.class.equals(param)) {
            return player.getName() == null ? player.getUniqueId().toString() : player.getName();
        }
        if (OfflinePlayer.class.isAssignableFrom(param)) {
            return player;
        }
        return null;
    }

    private boolean changePlayerCurrency(OfflinePlayer player, CurrencyRef currency, double amount, String reason, Operation operation) {
        if (!isWholeLong(amount) || currency.getType().isEmpty()) {
            return false;
        }
        long value = (long) amount;
        if (operation == Operation.DEPOSIT) {
            return playerCurrency.give(player.getUniqueId(), currency.getType(), value, null, reason);
        }
        if (operation == Operation.WITHDRAW) {
            return playerCurrency.take(player.getUniqueId(), currency.getType(), value, null, reason);
        }
        return playerCurrency.set(player.getUniqueId(), currency.getType(), value, null, reason);
    }

    private CurrencyRef resolve(CurrencyRef currency) {
        CurrencyRef value = currency == null ? defaultProvider : currency;
        CurrencyRef byKey = aliases.get(normalize(value.key()));
        if (byKey != null) {
            return byKey;
        }
        CurrencyRef byProvider = aliases.get(normalize(value.getProvider()));
        if (byProvider == null) {
            return value;
        }
        if (byProvider.getType().isEmpty() && !value.getType().isEmpty()) {
            return CurrencyRef.of(byProvider.getProvider(), value.getType());
        }
        return byProvider;
    }

    private EconomyResult failure(CurrencyRef currency, String message, double before, double after) {
        CurrencyRef resolved = resolve(currency);
        return EconomyResult.failure(resolved.key(), message, before, after);
    }

    private boolean isWhole(double amount) {
        return EconomyAmounts.isWhole(amount);
    }

    private boolean isWholeInt(double amount) {
        return isWhole(amount) && amount <= Integer.MAX_VALUE;
    }

    private boolean isWholeLong(double amount) {
        return isWhole(amount) && amount <= Long.MAX_VALUE;
    }

    private boolean validAmount(double amount, Operation operation) {
        return operation == Operation.SET ? EconomyAmounts.isSettable(amount) : EconomyAmounts.isPositive(amount);
    }

    private boolean isAssignable(Class<?> param, Object value) {
        if (value == null) {
            return !param.isPrimitive();
        }
        if (param.isPrimitive()) {
            return (param == int.class && value instanceof Integer)
                    || (param == long.class && value instanceof Long)
                    || (param == double.class && value instanceof Double)
                    || (param == boolean.class && value instanceof Boolean);
        }
        return param.isInstance(value);
    }

    private Method findStaticNoArg(Class<?> type, String name) {
        for (Method method : type.getMethods()) {
            if (method.getName().equals(name)
                    && method.getParameterTypes().length == 0
                    && Modifier.isStatic(method.getModifiers())) {
                return method;
            }
        }
        return null;
    }

    private String normalize(String value) {
        return value == null ? "" : value.trim().toLowerCase().replace('-', '_');
    }

    private void putDefaultAlias(String key, CurrencyRef currency) {
        String normalized = normalize(key);
        if (!aliases.containsKey(normalized)) {
            aliases.put(normalized, currency);
        }
    }

    private enum Operation {
        WITHDRAW,
        DEPOSIT,
        SET
    }

    private static final class Invocation {
        private final Object target;
        private final Method method;
        private final Object[] args;

        private Invocation(Object target, Method method, Object[] args) {
            this.target = Modifier.isStatic(method.getModifiers()) ? null : target;
            this.method = method;
            this.args = args;
        }

        private Object invoke() throws Exception {
            return method.invoke(target, args);
        }
    }
}
