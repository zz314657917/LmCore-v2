package cc.mcstory.lmcore.waterfallbridge;

import net.md_5.bungee.api.Callback;
import net.md_5.bungee.api.ServerPing;
import net.md_5.bungee.api.config.ServerInfo;
import net.md_5.bungee.api.connection.ProxiedPlayer;
import net.md_5.bungee.api.event.PlayerDisconnectEvent;
import net.md_5.bungee.api.event.ServerConnectEvent;
import net.md_5.bungee.api.event.ServerConnectedEvent;
import net.md_5.bungee.api.plugin.Listener;
import net.md_5.bungee.api.scheduler.ScheduledTask;
import net.md_5.bungee.event.EventHandler;

import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.TimeUnit;

public final class ProxyTransferCoordinator implements Listener {
    static final long TARGET_PROBE_TIMEOUT_MS = 2000L;
    static final long TARGET_CONNECT_TIMEOUT_MS = 10000L;

    private final LmCoreWaterfallBridgePlugin plugin;
    private final ConcurrentMap<UUID, PendingRoute> pendingRoutes = new ConcurrentHashMap<UUID, PendingRoute>();
    private volatile boolean stopped;

    ProxyTransferCoordinator(LmCoreWaterfallBridgePlugin plugin) {
        this.plugin = plugin;
    }

    CompletableFuture<RouteResult> transfer(final ProxiedPlayer player, final ServerInfo target) {
        if (stopped) {
            return completed(RouteResult.failure("SHUTDOWN", "proxy transfer coordinator is stopped"));
        }
        if (player == null || player.getUniqueId() == null || !player.isConnected()) {
            return completed(RouteResult.failure("PLAYER_OFFLINE", "player is not connected to the proxy"));
        }
        if (target == null) {
            return completed(RouteResult.failure("TARGET_NOT_FOUND", "target server is not registered"));
        }
        if (player.getServer() != null && player.getServer().getInfo() != null
                && target.getName().equalsIgnoreCase(player.getServer().getInfo().getName())) {
            return completed(RouteResult.success("ALREADY_CONNECTED", "player is already connected to target server"));
        }

        final PendingRoute pending = new PendingRoute(player.getUniqueId(), target.getName());
        PendingRoute previous = pendingRoutes.putIfAbsent(player.getUniqueId(), pending);
        if (previous != null) {
            return completed(RouteResult.failure("TRANSFER_IN_PROGRESS", "another proxy transfer is already in progress"));
        }
        pending.result.whenComplete((result, throwable) -> {
            pendingRoutes.remove(pending.playerId, pending);
            cancel(pending.probeTimeout);
            cancel(pending.connectTimeout);
        });

        try {
            pending.probeTimeout = plugin.getProxy().getScheduler().schedule(
                    plugin,
                    new Runnable() {
                        @Override
                        public void run() {
                            pending.probeTimedOut();
                        }
                    },
                    TARGET_PROBE_TIMEOUT_MS,
                    TimeUnit.MILLISECONDS
            );
            target.ping(new Callback<ServerPing>() {
                @Override
                public void done(ServerPing result, Throwable error) {
                    if (pending.result.isDone()) {
                        return;
                    }
                    if (error != null || result == null) {
                        pending.targetUnavailable(safeMessage(error));
                        return;
                    }
                    beginConnect(player, target, pending);
                }
            });
        } catch (Exception exception) {
            pending.targetUnavailable(safeMessage(exception));
        }
        return pending.result;
    }

    void shutdown() {
        stopped = true;
        for (PendingRoute pending : pendingRoutes.values()) {
            pending.shutdown();
        }
        pendingRoutes.clear();
    }

    @EventHandler
    public void onServerConnected(ServerConnectedEvent event) {
        if (event == null || event.getPlayer() == null || event.getServer() == null || event.getServer().getInfo() == null) {
            return;
        }
        completeConnected(event.getPlayer().getUniqueId(), event.getServer().getInfo().getName());
    }

    @EventHandler
    public void onPlayerDisconnect(PlayerDisconnectEvent event) {
        if (event == null || event.getPlayer() == null) {
            return;
        }
        PendingRoute pending = pendingRoutes.get(event.getPlayer().getUniqueId());
        if (pending != null) {
            pending.playerDisconnected();
        }
    }

    boolean completeConnected(UUID playerId, String serverId) {
        PendingRoute pending = pendingRoutes.get(playerId);
        if (pending == null || serverId == null || !pending.targetServerId.equalsIgnoreCase(serverId)) {
            return false;
        }
        return pending.connected(serverId);
    }

    private void beginConnect(ProxiedPlayer player, ServerInfo target, final PendingRoute pending) {
        if (pending.result.isDone()) {
            return;
        }
        cancel(pending.probeTimeout);
        try {
            pending.connectTimeout = plugin.getProxy().getScheduler().schedule(
                    plugin,
                    new Runnable() {
                        @Override
                        public void run() {
                            pending.connectTimedOut();
                        }
                    },
                    TARGET_CONNECT_TIMEOUT_MS,
                    TimeUnit.MILLISECONDS
            );
            player.connect(target, ServerConnectEvent.Reason.PLUGIN_MESSAGE);
        } catch (Exception exception) {
            pending.connectFailed(safeMessage(exception));
        }
    }

    private CompletableFuture<RouteResult> completed(RouteResult result) {
        CompletableFuture<RouteResult> future = new CompletableFuture<RouteResult>();
        future.complete(result);
        return future;
    }

    private void cancel(ScheduledTask task) {
        if (task != null) {
            task.cancel();
        }
    }

    private String safeMessage(Throwable throwable) {
        String message = throwable == null ? null : throwable.getMessage();
        return message == null || message.trim().isEmpty()
                ? (throwable == null ? "target server did not respond" : throwable.getClass().getSimpleName())
                : message;
    }

    static final class PendingRoute {
        private final UUID playerId;
        private final String targetServerId;
        private final CompletableFuture<RouteResult> result = new CompletableFuture<RouteResult>();
        private volatile ScheduledTask probeTimeout;
        private volatile ScheduledTask connectTimeout;

        PendingRoute(UUID playerId, String targetServerId) {
            this.playerId = playerId;
            this.targetServerId = targetServerId;
        }

        CompletableFuture<RouteResult> result() {
            return result;
        }

        boolean connected(String serverId) {
            if (serverId == null || !targetServerId.equalsIgnoreCase(serverId)) {
                return false;
            }
            return complete(RouteResult.success("OK", "player connected to target server"));
        }

        boolean probeTimedOut() {
            return complete(RouteResult.failure("TARGET_UNAVAILABLE", "target server probe timed out"));
        }

        boolean targetUnavailable(String message) {
            return complete(RouteResult.failure("TARGET_UNAVAILABLE", message));
        }

        boolean connectTimedOut() {
            return complete(RouteResult.failure("CONNECT_TIMEOUT", "player did not connect to target server in time"));
        }

        boolean connectFailed(String message) {
            return complete(RouteResult.failure("CONNECT_FAILED", message));
        }

        boolean playerDisconnected() {
            return complete(RouteResult.failure("PLAYER_OFFLINE", "player disconnected during proxy transfer"));
        }

        boolean shutdown() {
            return complete(RouteResult.failure("SHUTDOWN", "proxy transfer coordinator stopped"));
        }

        private boolean complete(RouteResult routeResult) {
            return result.complete(routeResult);
        }
    }

    static final class RouteResult {
        private final boolean success;
        private final String code;
        private final String message;

        private RouteResult(boolean success, String code, String message) {
            this.success = success;
            this.code = code == null ? "UNKNOWN" : code;
            this.message = message == null || message.trim().isEmpty() ? this.code : message;
        }

        static RouteResult success(String code, String message) {
            return new RouteResult(true, code, message);
        }

        static RouteResult failure(String code, String message) {
            return new RouteResult(false, code, message);
        }

        boolean isSuccess() {
            return success;
        }

        String getCode() {
            return code;
        }

        String getMessage() {
            return message;
        }
    }
}
