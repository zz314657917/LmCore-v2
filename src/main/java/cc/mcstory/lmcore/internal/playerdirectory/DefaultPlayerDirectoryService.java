package cc.mcstory.lmcore.internal.playerdirectory;

import cc.mcstory.lmcore.api.PlayerDirectoryEntry;
import cc.mcstory.lmcore.api.PlayerDirectoryService;
import cc.mcstory.lmcore.api.ServerIdentityService;
import org.bukkit.Bukkit;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public final class DefaultPlayerDirectoryService implements PlayerDirectoryService {
    private static final int PROTOCOL_MAGIC = 0x4C4D4342;
    private static final byte PROTOCOL_VERSION = 2;
    private static final byte OP_LIST_PLAYERS = 2;
    private static final int MAX_PLAYER_COUNT = 10000;

    private final JavaPlugin plugin;
    private final ServerIdentityService serverIdentity;

    private volatile boolean bridgeEnabled;
    private volatile String bridgeHost = "127.0.0.1";
    private volatile int bridgePort = 19132;
    private volatile String bridgeSecret = "";
    private volatile int connectTimeoutMs = 3000;
    private volatile int readTimeoutMs = 3000;
    private volatile String lastStatus = "not initialized";

    public DefaultPlayerDirectoryService(JavaPlugin plugin, ServerIdentityService serverIdentity) {
        this.plugin = plugin;
        this.serverIdentity = serverIdentity;
    }

    public synchronized void reload(FileConfiguration config) {
        bridgeEnabled = config.getBoolean("server.proxy-bridge.enabled", false);
        bridgeHost = defaultIfBlank(config.getString("server.proxy-bridge.host"), "127.0.0.1");
        bridgePort = normalizePort(config.getInt("server.proxy-bridge.port", 19132), 19132);
        bridgeSecret = trimToEmpty(config.getString("server.proxy-bridge.shared-secret"));
        connectTimeoutMs = positiveInt(config.getInt("server.proxy-bridge.connect-timeout-ms", 3000), 3000);
        readTimeoutMs = positiveInt(config.getInt("server.proxy-bridge.read-timeout-ms", 3000), 3000);
        lastStatus = bridgeEnabled
                ? "bridge enabled, endpoint=" + bridgeHost + ":" + bridgePort
                : "local-only";
    }

    public synchronized void shutdown() {
        lastStatus = "stopped";
    }

    @Override
    public List<PlayerDirectoryEntry> listOnlinePlayers() {
        if (!bridgeEnabled) {
            List<PlayerDirectoryEntry> entries = listLocalPlayers();
            lastStatus = "local-only, count=" + entries.size();
            return entries;
        }
        if (bridgeSecret.isEmpty()) {
            List<PlayerDirectoryEntry> entries = listLocalPlayers();
            lastStatus = "bridge fallback to local, shared secret is empty, count=" + entries.size();
            return entries;
        }
        try {
            List<PlayerDirectoryEntry> entries = listFromBridge();
            lastStatus = "bridge available, endpoint=" + bridgeHost + ":" + bridgePort + ", count=" + entries.size();
            return entries;
        } catch (Exception e) {
            List<PlayerDirectoryEntry> entries = listLocalPlayers();
            lastStatus = "bridge fallback to local, reason=" + safeMessage(e) + ", count=" + entries.size();
            plugin.getLogger().warning("LmCore player directory bridge failed: " + safeMessage(e));
            return entries;
        }
    }

    @Override
    public Optional<PlayerDirectoryEntry> findOnlinePlayer(UUID playerId) {
        if (playerId == null) {
            return Optional.empty();
        }
        for (PlayerDirectoryEntry entry : listOnlinePlayers()) {
            if (playerId.equals(entry.getPlayerId())) {
                return Optional.of(entry);
            }
        }
        return Optional.empty();
    }

    @Override
    public String statusMessage() {
        return lastStatus;
    }

    private List<PlayerDirectoryEntry> listLocalPlayers() {
        List<PlayerDirectoryEntry> entries = new ArrayList<PlayerDirectoryEntry>();
        String currentServerId = defaultIfBlank(serverIdentity.serverId(), "default");
        for (Player player : Bukkit.getOnlinePlayers()) {
            entries.add(new PlayerDirectoryEntry(player.getUniqueId(), player.getName(), currentServerId));
        }
        sort(entries);
        return entries;
    }

    private List<PlayerDirectoryEntry> listFromBridge() throws IOException {
        Socket socket = new Socket();
        try {
            socket.connect(new InetSocketAddress(bridgeHost, bridgePort), connectTimeoutMs);
            socket.setSoTimeout(readTimeoutMs);

            DataOutputStream out = new DataOutputStream(socket.getOutputStream());
            out.writeInt(PROTOCOL_MAGIC);
            out.writeByte(PROTOCOL_VERSION);
            out.writeByte(OP_LIST_PLAYERS);
            out.writeUTF(bridgeSecret);
            out.flush();

            DataInputStream in = new DataInputStream(socket.getInputStream());
            int magic = in.readInt();
            if (magic != PROTOCOL_MAGIC) {
                throw new IOException("unexpected protocol magic");
            }
            byte version = in.readByte();
            if (version != PROTOCOL_VERSION) {
                throw new IOException("unsupported protocol version " + version);
            }
            boolean success = in.readBoolean();
            String code = in.readUTF();
            String message = in.readUTF();
            int count = in.readInt();
            if (!success) {
                throw new IOException(code + (message.isEmpty() ? "" : ":" + message));
            }
            if (count < 0 || count > MAX_PLAYER_COUNT) {
                throw new IOException("invalid player count " + count);
            }

            List<PlayerDirectoryEntry> entries = new ArrayList<PlayerDirectoryEntry>(count);
            for (int index = 0; index < count; index++) {
                String rawUuid = in.readUTF();
                String playerName = in.readUTF();
                String serverId = in.readUTF();
                entries.add(new PlayerDirectoryEntry(UUID.fromString(rawUuid), playerName, serverId));
            }
            sort(entries);
            return entries;
        } finally {
            try {
                socket.close();
            } catch (IOException ignored) {
            }
        }
    }

    private void sort(List<PlayerDirectoryEntry> entries) {
        Collections.sort(entries, new Comparator<PlayerDirectoryEntry>() {
            @Override
            public int compare(PlayerDirectoryEntry left, PlayerDirectoryEntry right) {
                int serverCompare = normalize(left.getServerId()).compareTo(normalize(right.getServerId()));
                if (serverCompare != 0) {
                    return serverCompare;
                }
                int nameCompare = normalize(left.getPlayerName()).compareTo(normalize(right.getPlayerName()));
                if (nameCompare != 0) {
                    return nameCompare;
                }
                return String.valueOf(left.getPlayerId()).compareTo(String.valueOf(right.getPlayerId()));
            }
        });
    }

    private String normalize(String value) {
        return trimToEmpty(value).toLowerCase();
    }

    private int positiveInt(int value, int fallback) {
        return value > 0 ? value : fallback;
    }

    private int normalizePort(int value, int fallback) {
        return value > 0 && value <= 65535 ? value : fallback;
    }

    private String defaultIfBlank(String value, String fallback) {
        String normalized = trimToEmpty(value);
        return normalized.isEmpty() ? fallback : normalized;
    }

    private String trimToEmpty(String value) {
        return value == null ? "" : value.trim();
    }

    private String safeMessage(Throwable throwable) {
        String message = throwable == null ? null : throwable.getMessage();
        if (message == null || message.trim().isEmpty()) {
            return throwable == null ? "unknown" : throwable.getClass().getSimpleName();
        }
        return message.trim();
    }
}
