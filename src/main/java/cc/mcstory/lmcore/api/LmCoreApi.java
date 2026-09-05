package cc.mcstory.lmcore.api;

import org.bukkit.Bukkit;
import org.bukkit.plugin.RegisteredServiceProvider;

public final class LmCoreApi {
    private LmCoreApi() {
    }

    public static <T> boolean isAvailable(Class<T> serviceType) {
        return get(serviceType) != null;
    }

    public static <T> T get(Class<T> serviceType) {
        if (serviceType == null) {
            throw new IllegalArgumentException("serviceType is null");
        }
        RegisteredServiceProvider<T> registration = Bukkit.getServicesManager().getRegistration(serviceType);
        return registration == null ? null : registration.getProvider();
    }

    public static <T> T require(Class<T> serviceType) {
        T service = get(serviceType);
        if (service == null) {
            throw new IllegalStateException("LmCore service is not available: " + serviceType.getName());
        }
        return service;
    }

    public static DatabaseRegistryService databases() {
        return require(DatabaseRegistryService.class);
    }

    public static DatabaseService database() {
        return databases().database();
    }

    public static DatabaseService database(String profileName) {
        return databases().database(profileName);
    }

    public static ServerIdentityService serverIdentity() {
        return require(ServerIdentityService.class);
    }

    public static PlayerDirectoryService playerDirectory() {
        return require(PlayerDirectoryService.class);
    }

    public static ProxyTransferService proxyTransfers() {
        return require(ProxyTransferService.class);
    }

    public static RedisEventService redis() {
        return get(RedisEventService.class);
    }

    public static RedisEventService requireRedis() {
        return require(RedisEventService.class);
    }

    public static PlayerStateSyncService playerStates() {
        return require(PlayerStateSyncService.class);
    }

    public static ExpressionService expressions() {
        return require(ExpressionService.class);
    }

    public static RuleService rules() {
        return require(RuleService.class);
    }

    public static ActionService actions() {
        return require(ActionService.class);
    }

    public static CostService costs() {
        return require(CostService.class);
    }

    public static RewardService rewards() {
        return require(RewardService.class);
    }

    public static ExecutionService execution() {
        return require(ExecutionService.class);
    }

    public static String serverId() {
        return serverIdentity().serverId();
    }

    public static String serverGroup() {
        return serverIdentity().serverGroup();
    }

    public static String serverDisplayName() {
        return serverIdentity().serverDisplayName();
    }
}
