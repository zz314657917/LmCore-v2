package cc.mcstory.lmcore.internal;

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
import cc.mcstory.lmcore.internal.ai.DefaultAiService;
import cc.mcstory.lmcore.internal.chat.DefaultChatService;
import cc.mcstory.lmcore.internal.compat.DefaultCompatService;
import cc.mcstory.lmcore.internal.config.ConfigDefaultsSupport;
import cc.mcstory.lmcore.internal.config.DefaultConfigService;
import cc.mcstory.lmcore.internal.database.DatabaseReloadResult;
import cc.mcstory.lmcore.internal.database.DefaultDatabaseService;
import cc.mcstory.lmcore.internal.diagnostics.DefaultDiagnosticsService;
import cc.mcstory.lmcore.internal.economy.DefaultEconomyService;
import cc.mcstory.lmcore.internal.format.DefaultFormatService;
import cc.mcstory.lmcore.internal.item.DefaultItemService;
import cc.mcstory.lmcore.internal.json.DefaultJsonService;
import cc.mcstory.lmcore.internal.message.DefaultMessageService;
import cc.mcstory.lmcore.internal.pagination.DefaultPaginationService;
import cc.mcstory.lmcore.internal.placeholder.DefaultPlaceholderService;
import cc.mcstory.lmcore.internal.playerstate.DefaultPlayerStateSyncService;
import cc.mcstory.lmcore.internal.playerstate.PlayerStateTransferBarrierListener;
import cc.mcstory.lmcore.internal.playercurrency.DefaultPlayerCurrencyService;
import cc.mcstory.lmcore.internal.playerdirectory.DefaultPlayerDirectoryService;
import cc.mcstory.lmcore.internal.logs.DefaultLogCleanupService;
import cc.mcstory.lmcore.internal.redis.DefaultRedisEventService;
import cc.mcstory.lmcore.internal.runtime.DefaultActionService;
import cc.mcstory.lmcore.internal.runtime.DefaultCostService;
import cc.mcstory.lmcore.internal.runtime.DefaultExecutionService;
import cc.mcstory.lmcore.internal.runtime.DefaultExpressionService;
import cc.mcstory.lmcore.internal.runtime.DefaultRewardService;
import cc.mcstory.lmcore.internal.runtime.DefaultRuleService;
import cc.mcstory.lmcore.internal.scheduler.DefaultSchedulerService;
import cc.mcstory.lmcore.internal.server.DefaultServerIdentityService;
import cc.mcstory.lmcore.internal.server.DefaultProxyTransferService;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.ArrayList;
import java.util.List;
import java.util.logging.Level;

public final class LmCoreServiceImpl implements CoreLifecycle {
    private final JavaPlugin plugin;
    private final DefaultDatabaseService databases;
    private final DefaultJsonService json;
    private final DefaultAiService ai;
    private final DefaultChatService chat;
    private final DefaultPlayerCurrencyService playerCurrency;
    private final DefaultEconomyService economy;
    private final DefaultPlaceholderService placeholders;
    private final DefaultCompatService compat;
    private final DefaultItemService items;
    private final DefaultFormatService format;
    private final DefaultPaginationService pagination;
    private final DefaultConfigService configs;
    private final DefaultMessageService messages;
    private final DefaultSchedulerService scheduler;
    private final DefaultDiagnosticsService diagnostics;
    private final DefaultServerIdentityService serverIdentity;
    private final DefaultPlayerDirectoryService playerDirectory;
    private final DefaultProxyTransferService proxyTransfers;
    private final DefaultRedisEventService redis;
    private final DefaultPlayerStateSyncService playerStates;
    private final PlayerStateTransferBarrierListener playerStateTransferBarrier;
    private final DefaultLogCleanupService logCleanup;
    private final DefaultExpressionService expressions;
    private final DefaultRuleService rules;
    private final DefaultActionService actions;
    private final DefaultCostService costs;
    private final DefaultRewardService rewards;
    private final DefaultExecutionService execution;
    private volatile long playerStateDisconnectReleaseTimeoutMillis = 5000L;

    public LmCoreServiceImpl(JavaPlugin plugin) {
        this.plugin = plugin;
        this.json = new DefaultJsonService();
        this.scheduler = new DefaultSchedulerService(plugin);
        this.databases = new DefaultDatabaseService(plugin);
        this.messages = new DefaultMessageService();
        this.ai = new DefaultAiService(plugin, json, scheduler);
        this.chat = new DefaultChatService(plugin);
        this.compat = new DefaultCompatService(messages);
        this.items = new DefaultItemService(plugin, compat);
        this.placeholders = new DefaultPlaceholderService();
        this.playerCurrency = new DefaultPlayerCurrencyService(plugin);
        this.economy = new DefaultEconomyService(plugin, playerCurrency);
        this.expressions = new DefaultExpressionService(economy, placeholders);
        this.rules = new DefaultRuleService(expressions);
        this.actions = new DefaultActionService(expressions, economy, items, plugin.getLogger(), true);
        this.costs = new DefaultCostService(actions);
        this.rewards = new DefaultRewardService(actions);
        this.execution = new DefaultExecutionService(expressions, messages, compat, scheduler, plugin, plugin.getLogger());
        this.format = new DefaultFormatService();
        this.pagination = new DefaultPaginationService();
        this.configs = new DefaultConfigService();
        this.serverIdentity = new DefaultServerIdentityService(plugin, scheduler);
        this.redis = new DefaultRedisEventService(plugin, scheduler, json, serverIdentity);
        this.playerStates = new DefaultPlayerStateSyncService(plugin, databases, serverIdentity, redis, json);
        this.playerStateTransferBarrier = new PlayerStateTransferBarrierListener(plugin, playerStates, serverIdentity);
        this.playerDirectory = new DefaultPlayerDirectoryService(plugin, serverIdentity);
        this.proxyTransfers = new DefaultProxyTransferService(plugin, scheduler, serverIdentity);
        this.logCleanup = new DefaultLogCleanupService(plugin, scheduler);
        this.diagnostics = new DefaultDiagnosticsService(
                plugin,
                serverIdentity,
                playerDirectory,
                databases,
                playerStates,
                redis,
                placeholders,
                playerCurrency,
                economy,
                expressions,
                rules,
                actions,
                costs,
                rewards,
                execution,
                ai,
                chat,
                compat
        );
    }

    public DatabaseRegistryService databases() {
        return databases;
    }

    public DatabaseService database() {
        return databases.database();
    }

    public DatabaseService database(String pluginName) {
        return databases.database(pluginName);
    }

    public ServerIdentityService serverIdentity() {
        return serverIdentity;
    }

    public PlayerDirectoryService playerDirectory() {
        return playerDirectory;
    }

    public ProxyTransferService proxyTransfers() {
        return proxyTransfers;
    }

    public RedisEventService redis() {
        return redis;
    }

    public PlayerStateSyncService playerStates() {
        return playerStates;
    }

    public PlayerStateTransferBarrierListener playerStateTransferBarrier() {
        return playerStateTransferBarrier;
    }

    public long playerStateDisconnectReleaseTimeoutMillis() {
        return playerStateDisconnectReleaseTimeoutMillis;
    }

    public JsonService json() {
        return json;
    }

    public AiService ai() {
        return ai;
    }

    public ChatService chat() {
        return chat;
    }

    public PlayerCurrencyService playerCurrency() {
        return playerCurrency;
    }

    public EconomyService economy() {
        return economy;
    }

    public ExpressionService expressions() {
        return expressions;
    }

    public RuleService rules() {
        return rules;
    }

    public ActionService actions() {
        return actions;
    }

    public CostService costs() {
        return costs;
    }

    public RewardService rewards() {
        return rewards;
    }

    public ExecutionService execution() {
        return execution;
    }

    public PlaceholderService placeholders() {
        return placeholders;
    }

    public CompatService compat() {
        return compat;
    }

    public ItemService items() {
        return items;
    }

    public FormatService format() {
        return format;
    }

    public PaginationService pagination() {
        return pagination;
    }

    public ConfigService configs() {
        return configs;
    }

    public MessageService messages() {
        return messages;
    }

    public SchedulerService scheduler() {
        return scheduler;
    }

    public DiagnosticsService diagnostics() {
        return diagnostics;
    }

    public DefaultLogCleanupService logCleanup() {
        return logCleanup;
    }

    @Override
    public synchronized ReloadResult reload() {
        List<String> result = new ArrayList<String>();
        boolean success = true;

        ConfigDefaultsSupport.syncPluginConfig(plugin);
        FileConfiguration config = plugin.getConfig();

        serverIdentity.reload(config);
        result.add("server-identity: " + serverIdentity.statusMessage());

        playerDirectory.reload(config);
        result.add("player-directory: " + playerDirectory.statusMessage());

        proxyTransfers.reload(config);
        result.add("proxy-transfer: " + proxyTransfers.statusMessage());

        redis.reload(config);
        result.add("redis: " + redis.statusMessage());

        playerStates.reload(config);
        playerStateDisconnectReleaseTimeoutMillis = positiveLong(
                config.getLong("player-state.disconnect-release-timeout-ms", 5000L),
                5000L
        );

        playerStateTransferBarrier.reload(config);
        result.add("player-state-transfer-barrier: " + playerStateTransferBarrier.statusMessage());

        messages.reload(config);
        result.add("messages: reloaded");

        compat.reload(config);
        result.add("compat: " + compat.statusMessage());

        items.reload(config);
        result.add("items: reloaded");

        placeholders.reload(config);
        result.add("placeholder: " + placeholders.statusMessage());

        try {
            DatabaseReloadResult databaseResult = databases.reload(config);
            result.addAll(databaseResult.getMessages());
            if (!databaseResult.isSuccess()) {
                success = false;
            }
        } catch (Exception e) {
            success = false;
            plugin.getLogger().log(Level.WARNING, "数据库服务重载失败，已保留旧连接池。", e);
            result.add("database: failed, " + rootMessage(e));
        }

        ai.reload(config);
        result.add("ai: " + ai.statusMessage());

        chat.reload(config);
        result.add("chat: " + chat.statusMessage());

        playerCurrency.reload(config);
        result.add("player-currency: " + playerCurrency.statusMessage());

        economy.reload(config);
        result.add("economy: " + economy.statusMessage());

        expressions.reload(config);
        actions.configure(config.getBoolean("runtime.actions.log-failure", true));
        execution.configure(
                config.getBoolean("runtime.execution.enabled", true),
                config.getLong("runtime.execution.max-delay-millis", 600000L)
        );
        result.add("runtime: expressions=" + expressions.statusMessage()
                + ", rules=" + rules.statusMessage()
                + ", actions=" + actions.statusMessage()
                + ", costs=" + costs.statusMessage()
                + ", rewards=" + rewards.statusMessage()
                + ", execution=" + execution.statusMessage());

        logCleanup.reload(config);
        result.add("log-cleanup: " + logCleanup.statusMessage());

        return success ? ReloadResult.success(result) : ReloadResult.failure(result);
    }

    @Override
    public synchronized void shutdown() {
        playerDirectory.shutdown();
        proxyTransfers.shutdown();
        playerStateTransferBarrier.shutdown();
        serverIdentity.shutdown();
        playerStates.shutdown();
        redis.shutdown();
        logCleanup.shutdown();
        chat.shutdown();
        ai.shutdown();
        scheduler.shutdown();
        databases.shutdown();
    }

    private String rootMessage(Throwable throwable) {
        Throwable current = throwable;
        while (current.getCause() != null) {
            current = current.getCause();
        }
        return current.getMessage() == null ? current.getClass().getSimpleName() : current.getMessage();
    }

    private long positiveLong(long value, long fallback) {
        return value > 0L ? value : fallback;
    }
}
