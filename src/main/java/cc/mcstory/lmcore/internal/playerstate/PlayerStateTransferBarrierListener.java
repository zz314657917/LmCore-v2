package cc.mcstory.lmcore.internal.playerstate;

import cc.mcstory.lmcore.api.PlayerStateSyncService;
import cc.mcstory.lmcore.api.ServerIdentityService;
import cc.mcstory.lmcore.internal.server.ProxyBridgeSecretResolver;
import org.bukkit.Bukkit;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.plugin.messaging.PluginMessageListener;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.logging.Logger;

public final class PlayerStateTransferBarrierListener implements PluginMessageListener, PlayerStateTransferBarrierStatus {
    private final JavaPlugin plugin;
    private final PlayerStateSyncService playerStates;
    private final ServerIdentityService serverIdentity;
    private final Logger logger;

    private volatile boolean enabled;
    private volatile boolean configuredEnabled;
    private volatile String channel = PlayerStateTransferMessages.DEFAULT_CHANNEL;
    private volatile String sharedSecret = "";
    private volatile int timeoutMillis = 5000;
    private volatile String lastStatus = "not initialized";

    public PlayerStateTransferBarrierListener(JavaPlugin plugin,
                                              PlayerStateSyncService playerStates,
                                              ServerIdentityService serverIdentity) {
        this.plugin = plugin;
        this.playerStates = playerStates;
        this.serverIdentity = serverIdentity;
        this.logger = plugin.getLogger();
    }

    public synchronized void reload(FileConfiguration config) {
        unregisterChannels();
        configuredEnabled = config != null && config.getBoolean("player-state.proxy-transfer-barrier.enabled", true);
        enabled = configuredEnabled;
        channel = defaultIfBlank(
                config == null ? null : config.getString("player-state.proxy-transfer-barrier.channel"),
                PlayerStateTransferMessages.DEFAULT_CHANNEL
        );
        sharedSecret = ProxyBridgeSecretResolver.resolve(config);
        timeoutMillis = positiveInt(
                config == null ? 5000 : config.getInt("player-state.proxy-transfer-barrier.timeout-ms", 5000),
                5000
        );

        if (!configuredEnabled) {
            lastStatus = "disabled by config";
            return;
        }
        String secretError = ProxyBridgeSecretResolver.validationError(sharedSecret);
        if (!secretError.isEmpty()) {
            enabled = false;
            lastStatus = "disabled, " + secretError;
            logger.warning("LmCore player-state transfer barrier disabled: " + secretError + ".");
            return;
        }
        try {
            Bukkit.getMessenger().registerIncomingPluginChannel(plugin, channel, this);
            Bukkit.getMessenger().registerOutgoingPluginChannel(plugin, channel);
            lastStatus = "enabled, channel=" + channel + ", timeout-ms=" + timeoutMillis + ", shared-secret=configured";
        } catch (RuntimeException exception) {
            enabled = false;
            lastStatus = "disabled, channel registration failed: " + safeMessage(exception);
            logger.warning("LmCore player-state transfer barrier disabled: " + safeMessage(exception));
        }
    }

    public synchronized void shutdown() {
        unregisterChannels();
        enabled = false;
        lastStatus = "stopped";
    }

    @Override
    public String statusMessage() {
        return lastStatus;
    }

    @Override
    public List<String> statusLines() {
        List<String> lines = new ArrayList<String>();
        lines.add("详细状态: " + statusMessage());
        lines.add("风险提示: " + riskSummary());
        return lines;
    }

    @Override
    public void onPluginMessageReceived(String incomingChannel, Player player, byte[] payload) {
        if (!enabled || player == null || payload == null || !channel.equals(incomingChannel)) {
            return;
        }

        final PlayerStateTransferMessages.PrepareTransferRequest request;
        try {
            request = PlayerStateTransferMessages.readPrepareRequest(payload, sharedSecret);
        } catch (Exception exception) {
            logger.warning("LmCore ignored invalid player-state transfer request: " + safeMessage(exception));
            return;
        }

        final UUID playerId;
        try {
            playerId = UUID.fromString(request.playerUuid());
        } catch (Exception exception) {
            sendResult(player, request, false, "BAD_REQUEST", "invalid player uuid");
            return;
        }

        if (!player.getUniqueId().equals(playerId)) {
            sendResult(player, request, false, "BAD_REQUEST", "request player does not match message player");
            return;
        }

        if (!isLocalSourceServer(request.sourceServerId())) {
            sendResult(player, request, false, "BAD_REQUEST", "request source server does not match local server");
            return;
        }

        final int releaseTimeout = positiveInt(request.timeoutMillis(), timeoutMillis);
        Bukkit.getScheduler().runTaskAsynchronously(plugin, new Runnable() {
            @Override
            public void run() {
                boolean prepared = false;
                String code = "OK";
                String message = "prepared";
                try {
                    prepared = playerStates.prepareTransfer(
                            playerId,
                            request.transferId(),
                            request.fencingToken(),
                            request.targetServerId(),
                            request.deadlineAt(),
                            releaseTimeout
                    );
                    if (!prepared) {
                        code = "PREPARE_FAILED";
                        message = "player-state prepare returned false";
                    }
                } catch (Exception exception) {
                    code = "ERROR";
                    message = safeMessage(exception);
                }
                sendResult(player, request, prepared, code, message);
            }
        });
    }

    private void sendResult(final Player player,
                            final PlayerStateTransferMessages.PrepareTransferRequest request,
                            final boolean success,
                            final String code,
                            final String message) {
        Bukkit.getScheduler().runTask(plugin, new Runnable() {
            @Override
            public void run() {
                if (!enabled || player == null || !player.isOnline()) {
                    return;
                }
                try {
                    byte[] response = PlayerStateTransferMessages.writePrepareResult(
                            request.requestId(),
                            request.playerUuid(),
                            success,
                            code,
                            message,
                            sharedSecret
                    );
                    player.sendPluginMessage(plugin, channel, response);
                } catch (Exception exception) {
                    logger.warning("LmCore failed to send player-state transfer response: " + safeMessage(exception));
                }
            }
        });
    }

    private void unregisterChannels() {
        try {
            Bukkit.getMessenger().unregisterIncomingPluginChannel(plugin, channel, this);
        } catch (RuntimeException ignored) {
        }
        try {
            Bukkit.getMessenger().unregisterOutgoingPluginChannel(plugin, channel);
        } catch (RuntimeException ignored) {
        }
    }

    private int positiveInt(int value, int fallback) {
        return value > 0 ? value : fallback;
    }

    private String defaultIfBlank(String value, String fallback) {
        String normalized = trimToEmpty(value);
        return normalized.isEmpty() ? fallback : normalized;
    }

    private boolean isLocalSourceServer(String sourceServerId) {
        String expected = trimToEmpty(serverIdentity == null ? null : serverIdentity.serverId());
        String actual = trimToEmpty(sourceServerId);
        return !expected.isEmpty() && expected.equalsIgnoreCase(actual);
    }

    private String riskSummary() {
        if (!configuredEnabled) {
            return "PROXY_BARRIER_DISABLED";
        }
        String secretError = ProxyBridgeSecretResolver.validationError(sharedSecret);
        if (!secretError.isEmpty()) {
            return "PROXY_BARRIER_SECRET_INVALID";
        }
        if (!enabled) {
            return "PROXY_BARRIER_NOT_ACTIVE";
        }
        return "none";
    }

    private String trimToEmpty(String value) {
        return value == null ? "" : value.trim();
    }

    private String safeMessage(Throwable throwable) {
        String message = throwable == null ? null : throwable.getMessage();
        return message == null || message.trim().isEmpty()
                ? (throwable == null ? "unknown" : throwable.getClass().getSimpleName())
                : message;
    }
}
