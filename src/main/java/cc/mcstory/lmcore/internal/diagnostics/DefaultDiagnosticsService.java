package cc.mcstory.lmcore.internal.diagnostics;

import cc.mcstory.lmcore.api.AiService;
import cc.mcstory.lmcore.api.ActionService;
import cc.mcstory.lmcore.api.ChatService;
import cc.mcstory.lmcore.api.CompatService;
import cc.mcstory.lmcore.api.CostService;
import cc.mcstory.lmcore.api.DatabaseRegistryService;
import cc.mcstory.lmcore.api.DiagnosticsService;
import cc.mcstory.lmcore.api.EconomyService;
import cc.mcstory.lmcore.api.ExecutionService;
import cc.mcstory.lmcore.api.ExpressionService;
import cc.mcstory.lmcore.api.PlaceholderService;
import cc.mcstory.lmcore.api.PlayerDirectoryService;
import cc.mcstory.lmcore.api.PlayerCurrencyService;
import cc.mcstory.lmcore.api.PlayerStateSyncService;
import cc.mcstory.lmcore.api.RedisEventService;
import cc.mcstory.lmcore.api.RewardService;
import cc.mcstory.lmcore.api.RuleService;
import cc.mcstory.lmcore.api.ServerIdentityService;
import cc.mcstory.lmcore.internal.DatabaseStatusFormatter;
import cc.mcstory.lmcore.internal.compat.RuntimeCompatibilityStatus;
import com.google.gson.Gson;
import com.zaxxer.hikari.HikariDataSource;
import org.bukkit.Bukkit;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.java.JavaPlugin;

import java.net.URL;
import java.security.CodeSource;
import java.util.ArrayList;
import java.util.List;

public final class DefaultDiagnosticsService implements DiagnosticsService {
    private final JavaPlugin plugin;
    private final ServerIdentityService serverIdentity;
    private final PlayerDirectoryService playerDirectory;
    private final DatabaseRegistryService databases;
    private final PlayerStateSyncService playerStates;
    private final RedisEventService redis;
    private final PlaceholderService placeholders;
    private final PlayerCurrencyService playerCurrency;
    private final EconomyService economy;
    private final ExpressionService expressions;
    private final RuleService rules;
    private final ActionService actions;
    private final CostService costs;
    private final RewardService rewards;
    private final ExecutionService execution;
    private final AiService ai;
    private final ChatService chat;
    private final CompatService compat;

    public DefaultDiagnosticsService(JavaPlugin plugin,
                                     ServerIdentityService serverIdentity,
                                     PlayerDirectoryService playerDirectory,
                                     DatabaseRegistryService databases,
                                     PlayerStateSyncService playerStates,
                                     RedisEventService redis,
                                     PlaceholderService placeholders,
                                     PlayerCurrencyService playerCurrency,
                                     EconomyService economy,
                                     ExpressionService expressions,
                                     RuleService rules,
                                     ActionService actions,
                                     CostService costs,
                                     RewardService rewards,
                                     ExecutionService execution,
                                     AiService ai,
                                     ChatService chat,
                                     CompatService compat) {
        this.plugin = plugin;
        this.serverIdentity = serverIdentity;
        this.playerDirectory = playerDirectory;
        this.databases = databases;
        this.playerStates = playerStates;
        this.redis = redis;
        this.placeholders = placeholders;
        this.playerCurrency = playerCurrency;
        this.economy = economy;
        this.expressions = expressions;
        this.rules = rules;
        this.actions = actions;
        this.costs = costs;
        this.rewards = rewards;
        this.execution = execution;
        this.ai = ai;
        this.chat = chat;
        this.compat = compat;
    }

    @Override
    public List<String> collect() {
        List<String> lines = new ArrayList<String>();
        lines.add("LmCore: " + plugin.getDescription().getVersion());
        lines.add("Bukkit: " + Bukkit.getName() + " " + Bukkit.getVersion());
        lines.add("Java: " + System.getProperty("java.version"));
        lines.add("Runtime compatibility: " + RuntimeCompatibilityStatus.summary(
                compat,
                serverIdentity.statusMessage(),
                playerDirectory.statusMessage()));
        lines.add("Server: " + serverIdentity.serverId() + " [" + serverIdentity.serverGroup() + "] (" + serverIdentity.serverDisplayName() + ")");
        lines.add("Server identity: " + serverIdentity.statusMessage());
        lines.add("Player directory: " + playerDirectory.statusMessage());
        lines.add("Player state sync: " + playerStates.statusMessage());
        lines.add("Redis event service: " + redis.statusMessage());
        lines.add("Gson: visible, source=" + sourceOf(Gson.class));
        lines.add("HikariCP: bundled, source=" + sourceOf(HikariDataSource.class));
        lines.add("MySQL legacy driver com.mysql.jdbc.Driver: " + visible("com.mysql.jdbc.Driver"));
        lines.add("MySQL CJ driver com.mysql.cj.jdbc.Driver: " + visible("com.mysql.cj.jdbc.Driver"));

        Plugin placeholderApi = Bukkit.getPluginManager().getPlugin("PlaceholderAPI");
        lines.add("PlaceholderAPI plugin: " + (placeholderApi == null ? "missing" : placeholderApi.getDescription().getVersion()));
        lines.add("PlaceholderAPI API: " + visible("me.clip.placeholderapi.PlaceholderAPI"));
        lines.add("Placeholder service: " + placeholders.statusMessage());

        Plugin playerChat = Bukkit.getPluginManager().getPlugin("PlayerChat");
        lines.add("PlayerChat plugin: " + (playerChat == null ? "missing" : playerChat.getDescription().getVersion()));
        lines.add("PlayerChat channel event: " + visible("cn.handyplus.chat.event.PlayerChannelChatEvent"));
        lines.add("PlayerChat tell event: " + visible("cn.handyplus.chat.event.PlayerChannelTellEvent"));

        Plugin playerCurrencyPlugin = Bukkit.getPluginManager().getPlugin("PlayerCurrency");
        lines.add("PlayerCurrency plugin: " + (playerCurrencyPlugin == null ? "missing" : playerCurrencyPlugin.getDescription().getVersion()));
        lines.add("PlayerCurrency API: " + visible("cn.handyplus.currency.api.PlayerCurrencyApi"));
        lines.add("PlayerCurrency service: " + playerCurrency.statusMessage());

        Plugin vault = Bukkit.getPluginManager().getPlugin("Vault");
        lines.add("Vault plugin: " + (vault == null ? "missing" : vault.getDescription().getVersion()));
        lines.add("Vault Economy API: " + visible("net.milkbowl.vault.economy.Economy"));

        Plugin playerPoints = Bukkit.getPluginManager().getPlugin("PlayerPoints");
        lines.add("PlayerPoints plugin: " + (playerPoints == null ? "missing" : playerPoints.getDescription().getVersion()));
        lines.add("PlayerPoints API: " + visible("org.black_ixx.playerpoints.PlayerPointsAPI"));

        Plugin mythicMobs = Bukkit.getPluginManager().getPlugin("MythicMobs");
        lines.add("MythicMobs plugin: " + (mythicMobs == null ? "missing" : mythicMobs.getDescription().getVersion()));
        lines.add("MythicMobs item API: " + visibleFromPlugin(mythicMobs, "io.lumine.xikage.mythicmobs.MythicMobs"));

        Plugin neigeItems = Bukkit.getPluginManager().getPlugin("NeigeItems");
        lines.add("NeigeItems plugin: " + (neigeItems == null ? "missing" : neigeItems.getDescription().getVersion()));
        lines.add("NeigeItems item API: " + visibleFromPlugin(neigeItems, "pers.neige.neigeitems.manager.ItemManager"));

        lines.add("Economy service: " + economy.statusMessage());
        lines.add("Runtime expressions: " + expressions.statusMessage());
        lines.add("Runtime rules: " + rules.statusMessage());
        lines.add("Runtime actions: " + actions.statusMessage());
        lines.add("Runtime costs: " + costs.statusMessage());
        lines.add("Runtime rewards: " + rewards.statusMessage());
        lines.add("Runtime execution: " + execution.statusMessage());
        lines.addAll(DatabaseStatusFormatter.lines(databases));
        lines.add("AI: " + ai.statusMessage());
        lines.add("Chat: " + chat.statusMessage());
        lines.add("Compat: " + compat.statusMessage());
        return lines;
    }

    @Override
    public String summary() {
        return "database=" + databases.database().statusMessage()
                + ", ai=" + ai.statusMessage()
                + ", chat=" + chat.statusMessage()
                + ", player-currency=" + playerCurrency.statusMessage()
                + ", economy=" + economy.statusMessage()
                + ", runtime=" + expressions.statusMessage()
                + ", execution=" + execution.statusMessage()
                + ", placeholder=" + placeholders.statusMessage()
                + ", compat=" + compat.statusMessage()
                + ", player-directory=" + playerDirectory.statusMessage()
                + ", player-states=" + playerStates.statusMessage()
                + ", redis=" + redis.statusMessage()
                + ", server-identity=" + serverIdentity.statusMessage();
    }

    private String visible(String className) {
        try {
            Class<?> type = Class.forName(className);
            return "visible, source=" + sourceOf(type);
        } catch (ClassNotFoundException e) {
            return "missing";
        }
    }

    private String visibleFromPlugin(Plugin owner, String className) {
        if (owner == null || !owner.isEnabled()) {
            return "missing";
        }
        try {
            Class<?> type = Class.forName(className, false, owner.getClass().getClassLoader());
            return "visible, source=" + sourceOf(type);
        } catch (ClassNotFoundException e) {
            return "missing";
        } catch (LinkageError error) {
            return "incompatible: " + error.getClass().getSimpleName();
        }
    }

    private String sourceOf(Class<?> type) {
        try {
            CodeSource source = type.getProtectionDomain().getCodeSource();
            URL location = source == null ? null : source.getLocation();
            return location == null ? "unknown" : location.toString();
        } catch (Exception e) {
            return "unknown";
        }
    }
}
