package cc.mcstory.lmcore.command;

import cc.mcstory.lmcore.api.ActionService;
import cc.mcstory.lmcore.api.AiService;
import cc.mcstory.lmcore.api.ChatService;
import cc.mcstory.lmcore.api.CompatService;
import cc.mcstory.lmcore.api.CostService;
import cc.mcstory.lmcore.api.DatabaseRegistryService;
import cc.mcstory.lmcore.api.DiagnosticsService;
import cc.mcstory.lmcore.api.EconomyService;
import cc.mcstory.lmcore.api.ExecutionService;
import cc.mcstory.lmcore.api.ExpressionService;
import cc.mcstory.lmcore.api.ItemService;
import cc.mcstory.lmcore.api.MessageService;
import cc.mcstory.lmcore.api.PlaceholderService;
import cc.mcstory.lmcore.api.PlayerCurrencyService;
import cc.mcstory.lmcore.api.PlayerDirectoryService;
import cc.mcstory.lmcore.api.PlayerStateSyncService;
import cc.mcstory.lmcore.api.RedisEventService;
import cc.mcstory.lmcore.api.RewardService;
import cc.mcstory.lmcore.api.RuleService;
import cc.mcstory.lmcore.api.SchedulerService;
import cc.mcstory.lmcore.api.ServerIdentityService;
import cc.mcstory.lmcore.internal.CoreLifecycle;
import cc.mcstory.lmcore.internal.logs.DefaultLogCleanupService;
import cc.mcstory.lmcore.internal.playerstate.PlayerStateTransferBarrierStatus;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

public final class LmCoreCommandContext {
    private final JavaPlugin plugin;
    private final CoreLifecycle lifecycle;
    private final ServerIdentityService serverIdentity;
    private final PlayerDirectoryService playerDirectory;
    private final DatabaseRegistryService databases;
    private final PlayerStateSyncService playerStates;
    private final PlayerStateTransferBarrierStatus playerStateTransferBarrier;
    private final RedisEventService redis;
    private final AiService ai;
    private final ChatService chat;
    private final PlayerCurrencyService playerCurrency;
    private final EconomyService economy;
    private final ExpressionService expressions;
    private final RuleService rules;
    private final ActionService actions;
    private final CostService costs;
    private final RewardService rewards;
    private final ExecutionService execution;
    private final PlaceholderService placeholders;
    private final CompatService compat;
    private final ItemService items;
    private final MessageService messages;
    private final SchedulerService scheduler;
    private final DiagnosticsService diagnostics;
    private final DefaultLogCleanupService logCleanup;

    public LmCoreCommandContext(JavaPlugin plugin,
                                CoreLifecycle lifecycle,
                                ServerIdentityService serverIdentity,
                                PlayerDirectoryService playerDirectory,
                                DatabaseRegistryService databases,
                                PlayerStateSyncService playerStates,
                                PlayerStateTransferBarrierStatus playerStateTransferBarrier,
                                RedisEventService redis,
                                AiService ai,
                                ChatService chat,
                                PlayerCurrencyService playerCurrency,
                                EconomyService economy,
                                ExpressionService expressions,
                                RuleService rules,
                                ActionService actions,
                                CostService costs,
                                RewardService rewards,
                                ExecutionService execution,
                                PlaceholderService placeholders,
                                CompatService compat,
                                ItemService items,
                                MessageService messages,
                                SchedulerService scheduler,
                                DiagnosticsService diagnostics,
                                DefaultLogCleanupService logCleanup) {
        this.plugin = plugin;
        this.lifecycle = lifecycle;
        this.serverIdentity = serverIdentity;
        this.playerDirectory = playerDirectory;
        this.databases = databases;
        this.playerStates = playerStates;
        this.playerStateTransferBarrier = playerStateTransferBarrier;
        this.redis = redis;
        this.ai = ai;
        this.chat = chat;
        this.playerCurrency = playerCurrency;
        this.economy = economy;
        this.expressions = expressions;
        this.rules = rules;
        this.actions = actions;
        this.costs = costs;
        this.rewards = rewards;
        this.execution = execution;
        this.placeholders = placeholders;
        this.compat = compat;
        this.items = items;
        this.messages = messages;
        this.scheduler = scheduler;
        this.diagnostics = diagnostics;
        this.logCleanup = logCleanup;
    }

    JavaPlugin plugin() {
        return plugin;
    }

    CoreLifecycle lifecycle() {
        return lifecycle;
    }

    ServerIdentityService serverIdentity() {
        return serverIdentity;
    }

    PlayerDirectoryService playerDirectory() {
        return playerDirectory;
    }

    DatabaseRegistryService databases() {
        return databases;
    }

    PlayerStateSyncService playerStates() {
        return playerStates;
    }

    PlayerStateTransferBarrierStatus playerStateTransferBarrier() {
        return playerStateTransferBarrier;
    }

    RedisEventService redis() {
        return redis;
    }

    AiService ai() {
        return ai;
    }

    ChatService chat() {
        return chat;
    }

    PlayerCurrencyService playerCurrency() {
        return playerCurrency;
    }

    EconomyService economy() {
        return economy;
    }

    ExpressionService expressions() {
        return expressions;
    }

    RuleService rules() {
        return rules;
    }

    ActionService actions() {
        return actions;
    }

    CostService costs() {
        return costs;
    }

    RewardService rewards() {
        return rewards;
    }

    ExecutionService execution() {
        return execution;
    }

    PlaceholderService placeholders() {
        return placeholders;
    }

    CompatService compat() {
        return compat;
    }

    ItemService items() {
        return items;
    }

    MessageService messages() {
        return messages;
    }

    SchedulerService scheduler() {
        return scheduler;
    }

    DiagnosticsService diagnostics() {
        return diagnostics;
    }

    DefaultLogCleanupService logCleanup() {
        return logCleanup;
    }

    String joinArgs(String[] args, int start) {
        StringBuilder builder = new StringBuilder();
        for (int i = start; i < args.length; i++) {
            if (builder.length() > 0) {
                builder.append(' ');
            }
            builder.append(args[i]);
        }
        return builder.toString();
    }

    String joinValues(List<String> values) {
        StringBuilder builder = new StringBuilder();
        for (String value : values) {
            if (builder.length() > 0) {
                builder.append(", ");
            }
            builder.append(value);
        }
        return builder.toString();
    }

    Player resolveOnlinePlayer(CommandSender sender, String value) {
        if (value == null || value.trim().isEmpty()) {
            return null;
        }
        String target = value.trim();
        if (sender instanceof Player) {
            Player player = (Player) sender;
            if (target.equalsIgnoreCase(player.getName()) || target.equalsIgnoreCase(player.getUniqueId().toString())) {
                return player;
            }
        }
        try {
            Player exact = Bukkit.getPlayerExact(target);
            if (exact != null) {
                return exact;
            }
        } catch (RuntimeException ignored) {
        }
        try {
            UUID uuid = UUID.fromString(target);
            return Bukkit.getPlayer(uuid);
        } catch (IllegalArgumentException exception) {
            return null;
        } catch (RuntimeException exception) {
            return null;
        }
    }

    UUID resolvePlayerId(String value) {
        if (value == null || value.trim().isEmpty()) {
            return null;
        }
        try {
            return UUID.fromString(value.trim());
        } catch (IllegalArgumentException ignored) {
        }
        try {
            Player player = Bukkit.getPlayerExact(value.trim());
            return player == null ? null : player.getUniqueId();
        } catch (RuntimeException exception) {
            return null;
        }
    }

    int parsePositiveInt(String value, int fallback) {
        try {
            int parsed = Integer.parseInt(value);
            return parsed > 0 ? parsed : fallback;
        } catch (NumberFormatException exception) {
            return fallback;
        }
    }

    List<String> onlinePlayerNames() {
        List<String> names = new ArrayList<String>();
        for (Player player : Bukkit.getOnlinePlayers()) {
            names.add(player.getName());
        }
        return names;
    }

    String rootMessage(Throwable throwable) {
        Throwable current = throwable;
        while (current.getCause() != null) {
            current = current.getCause();
        }
        return current.getMessage() == null ? current.getClass().getSimpleName() : current.getMessage();
    }

    List<String> filter(List<String> values, String prefix) {
        String lower = prefix == null ? "" : prefix.toLowerCase(Locale.ENGLISH);
        List<String> result = new ArrayList<String>();
        for (String value : values) {
            if (value.toLowerCase(Locale.ENGLISH).startsWith(lower)) {
                result.add(value);
            }
        }
        return result;
    }
}
