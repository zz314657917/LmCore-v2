package cc.mcstory.lmcore;

import cc.mcstory.lmcore.api.AiService;
import cc.mcstory.lmcore.api.ActionService;
import cc.mcstory.lmcore.api.ChatService;
import cc.mcstory.lmcore.api.CompatService;
import cc.mcstory.lmcore.api.ConfigService;
import cc.mcstory.lmcore.api.CostService;
import cc.mcstory.lmcore.api.DatabaseRegistryService;
import cc.mcstory.lmcore.api.DatabaseService;
import cc.mcstory.lmcore.api.DiagnosticsService;
import cc.mcstory.lmcore.api.EconomyService;
import cc.mcstory.lmcore.api.ExecutionService;
import cc.mcstory.lmcore.api.ExpressionService;
import cc.mcstory.lmcore.api.FormatService;
import cc.mcstory.lmcore.api.ItemService;
import cc.mcstory.lmcore.api.JsonService;
import cc.mcstory.lmcore.api.MessageService;
import cc.mcstory.lmcore.api.PaginationService;
import cc.mcstory.lmcore.api.PlaceholderService;
import cc.mcstory.lmcore.api.PlayerDirectoryService;
import cc.mcstory.lmcore.api.PlayerCurrencyService;
import cc.mcstory.lmcore.api.PlayerStateSyncService;
import cc.mcstory.lmcore.api.ProxyTransferService;
import cc.mcstory.lmcore.api.RedisEventService;
import cc.mcstory.lmcore.api.ReloadResult;
import cc.mcstory.lmcore.api.RewardService;
import cc.mcstory.lmcore.api.RuleService;
import cc.mcstory.lmcore.api.SchedulerService;
import cc.mcstory.lmcore.api.ServerIdentityService;
import cc.mcstory.lmcore.command.LmCoreCommand;
import cc.mcstory.lmcore.command.LmCoreCommandContext;
import cc.mcstory.lmcore.internal.LmCoreServiceImpl;
import cc.mcstory.lmcore.internal.config.ConfigDefaultsSupport;
import cc.mcstory.lmcore.internal.placeholder.LmCorePlaceholderExpansion;
import org.bukkit.Bukkit;
import org.bukkit.command.PluginCommand;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerKickEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.ServicePriority;
import org.bukkit.plugin.java.JavaPlugin;

public final class LmCorePlugin extends JavaPlugin {
    private LmCoreServiceImpl service;
    private LmCorePlaceholderExpansion placeholderExpansion;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        ConfigDefaultsSupport.syncPluginConfig(this);

        service = new LmCoreServiceImpl(this);
        ReloadResult result = service.reload();

        registerService(DatabaseRegistryService.class, service.databases());
        registerService(DatabaseService.class, service.database());
        registerService(ServerIdentityService.class, service.serverIdentity());
        registerService(PlayerDirectoryService.class, service.playerDirectory());
        registerService(ProxyTransferService.class, service.proxyTransfers());
        registerService(RedisEventService.class, service.redis());
        registerService(PlayerStateSyncService.class, service.playerStates());
        registerService(JsonService.class, service.json());
        registerService(AiService.class, service.ai());
        registerService(ChatService.class, service.chat());
        registerService(PlayerCurrencyService.class, service.playerCurrency());
        registerService(EconomyService.class, service.economy());
        registerService(ExpressionService.class, service.expressions());
        registerService(RuleService.class, service.rules());
        registerService(ActionService.class, service.actions());
        registerService(CostService.class, service.costs());
        registerService(RewardService.class, service.rewards());
        registerService(ExecutionService.class, service.execution());
        registerService(PlaceholderService.class, service.placeholders());
        registerService(CompatService.class, service.compat());
        registerService(ItemService.class, service.items());
        registerService(FormatService.class, service.format());
        registerService(PaginationService.class, service.pagination());
        registerService(ConfigService.class, service.configs());
        registerService(MessageService.class, service.messages());
        registerService(SchedulerService.class, service.scheduler());
        registerService(DiagnosticsService.class, service.diagnostics());

        placeholderExpansion = new LmCorePlaceholderExpansion(this, service.placeholders(), service.serverIdentity());
        placeholderExpansion.register();
        Bukkit.getPluginManager().registerEvents(new Listener() {
            @EventHandler
            public void onQuit(PlayerQuitEvent event) {
                schedulePlayerStateRelease(event.getPlayer().getUniqueId());
            }

            @EventHandler
            public void onKick(PlayerKickEvent event) {
                schedulePlayerStateRelease(event.getPlayer().getUniqueId());
            }
        }, this);

        PluginCommand command = getCommand("lmcore");
        if (command != null) {
            LmCoreCommandContext commandContext = new LmCoreCommandContext(
                    this,
                    service,
                    service.serverIdentity(),
                    service.playerDirectory(),
                    service.databases(),
                    service.playerStates(),
                    service.playerStateTransferBarrier(),
                    service.redis(),
                    service.ai(),
                    service.chat(),
                    service.playerCurrency(),
                    service.economy(),
                    service.expressions(),
                    service.rules(),
                    service.actions(),
                    service.costs(),
                    service.rewards(),
                    service.execution(),
                    service.placeholders(),
                    service.compat(),
                    service.items(),
                    service.messages(),
                    service.scheduler(),
                    service.diagnostics(),
                    service.logCleanup()
            );
            LmCoreCommand executor = new LmCoreCommand(commandContext);
            command.setExecutor(executor);
            command.setTabCompleter(executor);
        }

        for (String message : result.getMessages()) {
            getLogger().info(message);
        }
        if (getConfig().getBoolean("diagnostics.log-on-start", true)) {
            for (String line : service.diagnostics().collect()) {
                getLogger().info(line);
            }
        }
    }

    @Override
    public void onDisable() {
        if (service == null) {
            return;
        }

        if (placeholderExpansion != null) {
            placeholderExpansion.unregisterCompat();
            placeholderExpansion = null;
        }

        unregisterService(DiagnosticsService.class, service.diagnostics());
        unregisterService(SchedulerService.class, service.scheduler());
        unregisterService(MessageService.class, service.messages());
        unregisterService(ConfigService.class, service.configs());
        unregisterService(PaginationService.class, service.pagination());
        unregisterService(FormatService.class, service.format());
        unregisterService(ItemService.class, service.items());
        unregisterService(CompatService.class, service.compat());
        unregisterService(PlaceholderService.class, service.placeholders());
        unregisterService(ExecutionService.class, service.execution());
        unregisterService(RewardService.class, service.rewards());
        unregisterService(CostService.class, service.costs());
        unregisterService(ActionService.class, service.actions());
        unregisterService(RuleService.class, service.rules());
        unregisterService(ExpressionService.class, service.expressions());
        unregisterService(EconomyService.class, service.economy());
        unregisterService(PlayerCurrencyService.class, service.playerCurrency());
        unregisterService(ChatService.class, service.chat());
        unregisterService(AiService.class, service.ai());
        unregisterService(JsonService.class, service.json());
        unregisterService(PlayerStateSyncService.class, service.playerStates());
        unregisterService(RedisEventService.class, service.redis());
        unregisterService(PlayerDirectoryService.class, service.playerDirectory());
        unregisterService(ProxyTransferService.class, service.proxyTransfers());
        unregisterService(ServerIdentityService.class, service.serverIdentity());
        unregisterService(DatabaseService.class, service.database());
        unregisterService(DatabaseRegistryService.class, service.databases());

        service.shutdown();
        service = null;
    }

    private <T> void registerService(Class<T> serviceType, T provider) {
        Bukkit.getServicesManager().register(serviceType, provider, this, ServicePriority.Normal);
    }

    private <T> void unregisterService(Class<T> serviceType, T provider) {
        Bukkit.getServicesManager().unregister(serviceType, provider);
    }

    private void schedulePlayerStateRelease(final java.util.UUID playerId) {
        final LmCoreServiceImpl current = service;
        if (current == null || playerId == null) {
            return;
        }
        current.scheduler().runAsync(this, new Runnable() {
            @Override
            public void run() {
                try {
                    current.playerStates().releaseAll(playerId, true, current.playerStateDisconnectReleaseTimeoutMillis());
                } catch (Exception exception) {
                    getLogger().warning("LmCore player-state release on disconnect failed for " + playerId + ": " + exception.getMessage());
                }
            }
        });
    }
}
