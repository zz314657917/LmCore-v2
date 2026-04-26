package cc.mcstory.lmcore.waterfallbridge;

import net.md_5.bungee.api.plugin.Plugin;
import net.md_5.bungee.config.Configuration;
import net.md_5.bungee.config.ConfigurationProvider;
import net.md_5.bungee.config.YamlConfiguration;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardOpenOption;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

public final class ProxyBridgeConfig {
    private final String listenerHost;
    private final int listenerPort;
    private final String sharedSecret;
    private final int socketTimeoutMs;
    private final boolean allowUniquePortFallback;
    private final boolean resolveHostnames;
    private final String defaultServerGroup;
    private final Map<String, String> serverGroups;
    private final boolean transferBarrierEnabled;
    private final int transferBarrierTimeoutMs;
    private final String transferBarrierChannel;
    private final String transferBarrierFailMessage;

    public ProxyBridgeConfig(String listenerHost, int listenerPort, String sharedSecret, int socketTimeoutMs,
                             boolean allowUniquePortFallback, boolean resolveHostnames,
                             String defaultServerGroup, Map<String, String> serverGroups,
                             boolean transferBarrierEnabled, int transferBarrierTimeoutMs,
                             String transferBarrierChannel, String transferBarrierFailMessage) {
        this.listenerHost = listenerHost;
        this.listenerPort = listenerPort;
        this.sharedSecret = sharedSecret;
        this.socketTimeoutMs = socketTimeoutMs;
        this.allowUniquePortFallback = allowUniquePortFallback;
        this.resolveHostnames = resolveHostnames;
        this.defaultServerGroup = trimToEmpty(defaultServerGroup);
        this.serverGroups = Collections.unmodifiableMap(new LinkedHashMap<String, String>(serverGroups));
        this.transferBarrierEnabled = transferBarrierEnabled;
        this.transferBarrierTimeoutMs = positive(transferBarrierTimeoutMs, 5000);
        this.transferBarrierChannel = defaultIfBlank(transferBarrierChannel, PlayerStateTransferMessages.DEFAULT_CHANNEL);
        this.transferBarrierFailMessage = defaultIfBlank(transferBarrierFailMessage, "角色数据正在保存，请稍后再试。");
    }

    public static ProxyBridgeConfig load(Plugin plugin) throws IOException {
        ensureDefaultConfig(plugin);
        File file = new File(plugin.getDataFolder(), "config.yml");
        Configuration root = ConfigurationProvider.getProvider(YamlConfiguration.class).load(file);
        return new ProxyBridgeConfig(
                defaultIfBlank(root.getString("listener.host", "127.0.0.1"), "127.0.0.1"),
                normalizePort(root.getInt("listener.port", 19132), 19132),
                trimToEmpty(root.getString("listener.shared-secret", "")),
                positive(root.getInt("listener.socket-timeout-ms", 3000), 3000),
                root.getBoolean("matcher.allow-unique-port-fallback", true),
                root.getBoolean("matcher.resolve-hostnames", true),
                root.getString("server-groups.default", ""),
                loadServerGroups(root),
                root.getBoolean("player-state-transfer-barrier.enabled", true),
                positive(root.getInt("player-state-transfer-barrier.timeout-ms", 5000), 5000),
                root.getString("player-state-transfer-barrier.channel", PlayerStateTransferMessages.DEFAULT_CHANNEL),
                root.getString("player-state-transfer-barrier.fail-message", "角色数据正在保存，请稍后再试。")
        );
    }

    public String getListenerHost() {
        return listenerHost;
    }

    public int getListenerPort() {
        return listenerPort;
    }

    public String getSharedSecret() {
        return sharedSecret;
    }

    public int getSocketTimeoutMs() {
        return socketTimeoutMs;
    }

    public boolean isAllowUniquePortFallback() {
        return allowUniquePortFallback;
    }

    public boolean isResolveHostnames() {
        return resolveHostnames;
    }

    public boolean isTransferBarrierEnabled() {
        return transferBarrierEnabled;
    }

    public int getTransferBarrierTimeoutMs() {
        return transferBarrierTimeoutMs;
    }

    public String getTransferBarrierChannel() {
        return transferBarrierChannel;
    }

    public String getTransferBarrierFailMessage() {
        return transferBarrierFailMessage;
    }

    public String resolveServerGroup(String serverId) {
        String normalizedServerId = trimToEmpty(serverId);
        if (normalizedServerId.isEmpty()) {
            return defaultIfBlank(defaultServerGroup, "default");
        }
        String configured = serverGroups.get(normalizedServerId);
        if (configured != null && !configured.isEmpty()) {
            return configured;
        }
        return defaultIfBlank(defaultServerGroup, normalizedServerId);
    }

    private static Map<String, String> loadServerGroups(Configuration root) {
        Map<String, String> groups = new LinkedHashMap<String, String>();
        if (root == null) {
            return groups;
        }
        Configuration groupSection = root.getSection("server-groups.groups");
        if (groupSection != null) {
            for (String groupName : groupSection.getKeys()) {
                String normalizedGroup = trimToEmpty(groupName);
                if (normalizedGroup.isEmpty()) {
                    continue;
                }
                for (String serverId : groupSection.getStringList(groupName)) {
                    String normalizedServerId = trimToEmpty(serverId);
                    if (!normalizedServerId.isEmpty()) {
                        groups.put(normalizedServerId, normalizedGroup);
                    }
                }
            }
        }

        // 兼容早期 server -> group 写法；新配置请使用 server-groups.groups。
        Configuration legacySection = root.getSection("server-groups.servers");
        if (legacySection == null) {
            return groups;
        }
        for (String serverId : legacySection.getKeys()) {
            String normalizedServerId = trimToEmpty(serverId);
            String group = trimToEmpty(legacySection.getString(serverId));
            if (!normalizedServerId.isEmpty() && !group.isEmpty()) {
                groups.put(normalizedServerId, group);
            }
        }
        return groups;
    }

    private static void ensureDefaultConfig(Plugin plugin) throws IOException {
        File dataFolder = plugin.getDataFolder();
        if (!dataFolder.exists() && !dataFolder.mkdirs()) {
            throw new IOException("无法创建目录: " + dataFolder.getAbsolutePath());
        }
        File target = new File(dataFolder, "config.yml");
        if (target.exists()) {
            appendMissingTransferBarrierBlock(target);
            return;
        }
        InputStream resource = plugin.getResourceAsStream("config.yml");
        if (resource == null) {
            throw new IOException("缺少默认资源 config.yml");
        }
        try {
            Files.copy(resource, target.toPath());
        } finally {
            resource.close();
        }
    }

    private static void appendMissingTransferBarrierBlock(File target) throws IOException {
        Configuration root = ConfigurationProvider.getProvider(YamlConfiguration.class).load(target);
        if (root.get("player-state-transfer-barrier.enabled") != null
                || root.getSection("player-state-transfer-barrier") != null) {
            return;
        }
        String separator = System.lineSeparator();
        String block = separator
                + "player-state-transfer-barrier:" + separator
                + "  # 启用后，玩家转服前先要求源服保存并 prepare LmCore 玩家状态；失败会取消本次转服。" + separator
                + "  # 请求会用 listener.shared-secret 签名；后端 LmCore 必须配置相同的 server.proxy-bridge.shared-secret。" + separator
                + "  enabled: true" + separator
                + "  timeout-ms: 5000" + separator
                + "  # Bukkit 1.12.2 plugin message channel 最多 20 字符；后端 LmCore 配置必须保持一致。" + separator
                + "  channel: \"LmCorePS\"" + separator
                + "  fail-message: \"角色数据正在保存，请稍后再试。\"" + separator;
        Files.write(target.toPath(), block.getBytes(StandardCharsets.UTF_8), StandardOpenOption.APPEND);
    }

    private static int normalizePort(int value, int fallback) {
        return value > 0 && value <= 65535 ? value : fallback;
    }

    private static int positive(int value, int fallback) {
        return value > 0 ? value : fallback;
    }

    private static String defaultIfBlank(String value, String fallback) {
        String normalized = trimToEmpty(value);
        return normalized.isEmpty() ? fallback : normalized;
    }

    private static String trimToEmpty(String value) {
        return value == null ? "" : value.trim();
    }
}
