package cc.mcstory.lmcore.waterfallbridge;

import net.md_5.bungee.api.ChatColor;
import net.md_5.bungee.api.config.ServerInfo;
import net.md_5.bungee.api.connection.ProxiedPlayer;
import net.md_5.bungee.api.connection.Server;
import net.md_5.bungee.api.event.PluginMessageEvent;
import net.md_5.bungee.api.event.ServerConnectEvent;
import net.md_5.bungee.api.plugin.Listener;
import net.md_5.bungee.event.EventHandler;

import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;

public final class PlayerStateTransferBarrier implements Listener {
    private final LmCoreWaterfallBridgePlugin plugin;
    private final ProxyBridgeConfig config;
    private final ConcurrentMap<String, PendingTransfer> pendingTransfers = new ConcurrentHashMap<String, PendingTransfer>();
    private final ConcurrentMap<UUID, String> bypassTargets = new ConcurrentHashMap<UUID, String>();
    private final ScheduledExecutorService timeoutExecutor;

    public PlayerStateTransferBarrier(LmCoreWaterfallBridgePlugin plugin, ProxyBridgeConfig config) {
        this.plugin = plugin;
        this.config = config;
        this.timeoutExecutor = Executors.newSingleThreadScheduledExecutor(new ThreadFactory() {
            @Override
            public Thread newThread(Runnable runnable) {
                Thread thread = new Thread(runnable, "LmCore-PlayerStateTransferBarrier");
                thread.setDaemon(true);
                return thread;
            }
        });
    }

    public void shutdown() {
        for (PendingTransfer pending : pendingTransfers.values()) {
            pending.complete(false, "SHUTDOWN", "transfer barrier stopped");
        }
        pendingTransfers.clear();
        bypassTargets.clear();
        timeoutExecutor.shutdownNow();
    }

    @EventHandler
    public void onServerConnect(ServerConnectEvent event) {
        if (!config.isTransferBarrierEnabled() || event == null || event.isCancelled()) {
            return;
        }
        ProxiedPlayer player = event.getPlayer();
        ServerInfo target = event.getTarget();
        if (player == null || target == null || player.getServer() == null || player.getServer().getInfo() == null) {
            return;
        }

        Server sourceConnection = player.getServer();
        ServerInfo source = sourceConnection.getInfo();
        if (!canAccessTarget(player, target)) {
            event.setCancelled(true);
            failTransfer(player, "player does not have access to target server " + target.getName());
            return;
        }
        if (!shouldIntercept(player.getUniqueId(), source.getName(), target.getName())) {
            return;
        }

        event.setCancelled(true);
        startPrepareTransfer(player, sourceConnection, source, target);
    }

    @EventHandler
    public void onPluginMessage(PluginMessageEvent event) {
        if (!config.isTransferBarrierEnabled() || event == null || !config.getTransferBarrierChannel().equals(event.getTag())) {
            return;
        }
        if (!(event.getSender() instanceof Server)) {
            return;
        }
        Server sender = (Server) event.getSender();
        event.setCancelled(true);
        try {
            PlayerStateTransferMessages.PrepareTransferResult result =
                    PlayerStateTransferMessages.readPrepareResult(event.getData(), config.getSharedSecret());
            PendingTransfer pending = pendingTransfers.get(result.requestId());
            if (pending == null) {
                return;
            }
            if (!isExpectedSource(pending.sourceServerId, sender)) {
                plugin.getLogger().warning("LmCoreWaterfallBridge ignored player-state transfer response from unexpected source.");
                return;
            }
            if (!pending.playerId.toString().equalsIgnoreCase(result.playerUuid())) {
                pending.complete(false, "BAD_RESPONSE", "response player uuid mismatch");
                return;
            }
            pending.complete(result.success(), result.code(), result.message());
        } catch (Exception exception) {
            plugin.getLogger().warning("LmCoreWaterfallBridge ignored invalid player-state transfer response: " + safeMessage(exception));
        }
    }

    boolean shouldIntercept(UUID playerId, String sourceServerId, String targetServerId) {
        if (playerId == null || isBlank(sourceServerId) || isBlank(targetServerId)) {
            return false;
        }
        if (sourceServerId.equalsIgnoreCase(targetServerId)) {
            return false;
        }
        String bypassTarget = bypassTargets.remove(playerId);
        return bypassTarget == null || !bypassTarget.equalsIgnoreCase(targetServerId);
    }

    void markBypass(UUID playerId, String targetServerId) {
        if (playerId != null && !isBlank(targetServerId)) {
            bypassTargets.put(playerId, targetServerId);
        }
    }

    boolean isExpectedSource(String expectedSourceServerId, Server sender) {
        if (isBlank(expectedSourceServerId) || sender == null || sender.getInfo() == null) {
            return false;
        }
        String actualSourceServerId = sender.getInfo().getName();
        return !isBlank(actualSourceServerId) && expectedSourceServerId.equalsIgnoreCase(actualSourceServerId);
    }

    private void startPrepareTransfer(final ProxiedPlayer player,
                                      final Server sourceConnection,
                                      final ServerInfo source,
                                      final ServerInfo target) {
        final String requestId = UUID.randomUUID().toString();
        final PendingTransfer pending = new PendingTransfer(
                requestId,
                player.getUniqueId(),
                source.getName(),
                target.getName()
        );
        PendingTransfer previous = pendingTransfers.putIfAbsent(requestId, pending);
        if (previous != null) {
            failTransfer(player, "duplicate transfer request id");
            return;
        }

        pending.timeout = timeoutExecutor.schedule(new Runnable() {
            @Override
            public void run() {
                pending.complete(false, "TIMEOUT", "source server did not acknowledge player-state release");
            }
        }, config.getTransferBarrierTimeoutMs(), TimeUnit.MILLISECONDS);

        pending.result.whenComplete((result, throwable) -> {
            runOnProxyScheduler(new Runnable() {
                @Override
                public void run() {
                    pendingTransfers.remove(requestId, pending);
                    if (pending.timeout != null) {
                        pending.timeout.cancel(false);
                    }
                    if (throwable != null) {
                        failTransfer(player, safeMessage(throwable));
                        return;
                    }
                    if (result != null && result.success) {
                        reconnectAfterRelease(player, target);
                        return;
                    }
                    String message = result == null ? "unknown transfer barrier failure" : result.message;
                    failTransfer(player, message);
                }
            });
        });

        try {
            byte[] payload = PlayerStateTransferMessages.writePrepareRequest(
                    requestId,
                    player.getUniqueId().toString(),
                    player.getName(),
                    source.getName(),
                    target.getName(),
                    config.getTransferBarrierTimeoutMs(),
                    config.getSharedSecret()
            );
            sourceConnection.sendData(config.getTransferBarrierChannel(), payload);
        } catch (Exception exception) {
            pending.complete(false, "SEND_FAILED", safeMessage(exception));
        }
    }

    void reconnectAfterRelease(ProxiedPlayer player, ServerInfo target) {
        if (player == null || target == null || !player.isConnected()) {
            return;
        }
        if (!canAccessTarget(player, target)) {
            failTransfer(player, "player does not have access to target server " + target.getName());
            return;
        }
        markBypass(player.getUniqueId(), target.getName());
        try {
            player.connect(target, ServerConnectEvent.Reason.PLUGIN_MESSAGE);
        } catch (Exception exception) {
            bypassTargets.remove(player.getUniqueId(), target.getName());
            if (plugin != null) {
                plugin.getLogger().log(Level.WARNING, "LmCoreWaterfallBridge failed to reconnect player after state release.", exception);
            }
            failTransfer(player, safeMessage(exception));
        }
    }

    boolean canAccessTarget(ProxiedPlayer player, ServerInfo target) {
        return player != null && target != null && target.canAccess(player);
    }

    private void failTransfer(ProxiedPlayer player, String detail) {
        if (player == null || !player.isConnected()) {
            return;
        }
        player.sendMessage(ChatColor.translateAlternateColorCodes('&', config.getTransferBarrierFailMessage()));
        if (plugin != null && !isBlank(detail)) {
            plugin.getLogger().warning("LmCoreWaterfallBridge blocked transfer for " + player.getName() + ": " + detail);
        }
    }

    private void runOnProxyScheduler(Runnable task) {
        if (task == null) {
            return;
        }
        if (plugin == null || plugin.getProxy() == null) {
            task.run();
            return;
        }
        plugin.getProxy().getScheduler().runAsync(plugin, task);
    }

    private String safeMessage(Throwable throwable) {
        String message = throwable == null ? null : throwable.getMessage();
        return isBlank(message) ? (throwable == null ? "unknown" : throwable.getClass().getSimpleName()) : message;
    }

    private boolean isBlank(String value) {
        return value == null || value.trim().isEmpty();
    }

    private static final class PendingTransfer {
        private final String requestId;
        private final UUID playerId;
        private final String sourceServerId;
        private final String targetServerId;
        private final CompletableFuture<TransferResult> result = new CompletableFuture<TransferResult>();
        private volatile ScheduledFuture<?> timeout;

        private PendingTransfer(String requestId, UUID playerId, String sourceServerId, String targetServerId) {
            this.requestId = requestId;
            this.playerId = playerId;
            this.sourceServerId = sourceServerId;
            this.targetServerId = targetServerId;
        }

        private void complete(boolean success, String code, String message) {
            result.complete(new TransferResult(success, code, message));
        }
    }

    private static final class TransferResult {
        private final boolean success;
        private final String code;
        private final String message;

        private TransferResult(boolean success, String code, String message) {
            this.success = success;
            this.code = code;
            this.message = message == null || message.trim().isEmpty() ? code : message;
        }
    }
}
