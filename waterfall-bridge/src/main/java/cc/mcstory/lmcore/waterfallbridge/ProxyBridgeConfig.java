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
    public static final int MIN_SHARED_SECRET_BYTES = 32;
    public static final int DEFAULT_WORKER_THREADS = 4;
    public static final int DEFAULT_WORKER_QUEUE_SIZE = 32;
    public static final int DEFAULT_REQUEST_DEADLINE_MS = 3000;
    public static final int DEFAULT_MAX_REQUEST_BYTES = 8192;
    public static final int DEFAULT_MAX_STRING_LENGTH = 256;
    public static final int DEFAULT_MAX_ADDRESS_CANDIDATES = 32;
    public static final int DEFAULT_AUTH_TIMESTAMP_SKEW_MS = 60000;
    public static final int DEFAULT_AUTH_NONCE_TTL_MS = 120000;

    private final String listenerHost;
    private final int listenerPort;
    private final String sharedSecret;
    private final int socketTimeoutMs;
    private final int workerThreads;
    private final int workerQueueSize;
    private final int requestDeadlineMs;
    private final int maxRequestBytes;
    private final int maxStringLength;
    private final int maxAddressCandidates;
    private final int authTimestampSkewMs;
    private final int authNonceTtlMs;
    private final boolean allowGlobalSecretFallback;
    private final Map<String, String> serverSecrets;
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
        this(listenerHost, listenerPort, sharedSecret, socketTimeoutMs,
                DEFAULT_WORKER_THREADS, DEFAULT_WORKER_QUEUE_SIZE,
                DEFAULT_REQUEST_DEADLINE_MS, DEFAULT_MAX_REQUEST_BYTES,
                DEFAULT_MAX_STRING_LENGTH, DEFAULT_MAX_ADDRESS_CANDIDATES,
                DEFAULT_AUTH_TIMESTAMP_SKEW_MS, DEFAULT_AUTH_NONCE_TTL_MS, false,
                Collections.<String, String>emptyMap(),
                allowUniquePortFallback, resolveHostnames,
                defaultServerGroup, serverGroups,
                transferBarrierEnabled, transferBarrierTimeoutMs,
                transferBarrierChannel, transferBarrierFailMessage);
    }

    public ProxyBridgeConfig(String listenerHost, int listenerPort, String sharedSecret, int socketTimeoutMs,
                             int workerThreads, int workerQueueSize,
                             int requestDeadlineMs, int maxRequestBytes,
                             int maxStringLength, int maxAddressCandidates,
                             int authTimestampSkewMs, int authNonceTtlMs,
                             boolean allowGlobalSecretFallback,
                             Map<String, String> serverSecrets,
                             boolean allowUniquePortFallback, boolean resolveHostnames,
                             String defaultServerGroup, Map<String, String> serverGroups,
                             boolean transferBarrierEnabled, int transferBarrierTimeoutMs,
                             String transferBarrierChannel, String transferBarrierFailMessage) {
        this.listenerHost = listenerHost;
        this.listenerPort = listenerPort;
        this.sharedSecret = requireSharedSecret(sharedSecret);
        this.socketTimeoutMs = positive(socketTimeoutMs, DEFAULT_REQUEST_DEADLINE_MS);
        this.workerThreads = positive(workerThreads, DEFAULT_WORKER_THREADS);
        this.workerQueueSize = positive(workerQueueSize, DEFAULT_WORKER_QUEUE_SIZE);
        this.requestDeadlineMs = positive(requestDeadlineMs, DEFAULT_REQUEST_DEADLINE_MS);
        this.maxRequestBytes = positive(maxRequestBytes, DEFAULT_MAX_REQUEST_BYTES);
        this.maxStringLength = positive(maxStringLength, DEFAULT_MAX_STRING_LENGTH);
        this.maxAddressCandidates = positive(maxAddressCandidates, DEFAULT_MAX_ADDRESS_CANDIDATES);
        this.authTimestampSkewMs = positive(authTimestampSkewMs, DEFAULT_AUTH_TIMESTAMP_SKEW_MS);
        this.authNonceTtlMs = positive(authNonceTtlMs, DEFAULT_AUTH_NONCE_TTL_MS);
        this.allowGlobalSecretFallback = allowGlobalSecretFallback;
        this.serverSecrets = Collections.unmodifiableMap(validateServerSecrets(serverSecrets));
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
                resolveSharedSecret(root),
                positive(root.getInt("listener.socket-timeout-ms", 3000), 3000),
                positive(root.getInt("listener.worker-threads", DEFAULT_WORKER_THREADS), DEFAULT_WORKER_THREADS),
                positive(root.getInt("listener.worker-queue-size", DEFAULT_WORKER_QUEUE_SIZE), DEFAULT_WORKER_QUEUE_SIZE),
                positive(root.getInt("listener.request-deadline-ms", DEFAULT_REQUEST_DEADLINE_MS), DEFAULT_REQUEST_DEADLINE_MS),
                positive(root.getInt("listener.max-request-bytes", DEFAULT_MAX_REQUEST_BYTES), DEFAULT_MAX_REQUEST_BYTES),
                positive(root.getInt("listener.max-string-length", DEFAULT_MAX_STRING_LENGTH), DEFAULT_MAX_STRING_LENGTH),
                positive(root.getInt("listener.max-address-candidates", DEFAULT_MAX_ADDRESS_CANDIDATES), DEFAULT_MAX_ADDRESS_CANDIDATES),
                positive(root.getInt("server-auth.timestamp-skew-ms", DEFAULT_AUTH_TIMESTAMP_SKEW_MS), DEFAULT_AUTH_TIMESTAMP_SKEW_MS),
                positive(root.getInt("server-auth.nonce-ttl-ms", DEFAULT_AUTH_NONCE_TTL_MS), DEFAULT_AUTH_NONCE_TTL_MS),
                root.getBoolean("server-auth.allow-global-secret-fallback", false),
                loadServerSecrets(root),
                root.getBoolean("matcher.allow-unique-port-fallback", false),
                root.getBoolean("matcher.resolve-hostnames", false),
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

    public int getWorkerThreads() {
        return workerThreads;
    }

    public int getWorkerQueueSize() {
        return workerQueueSize;
    }

    public int getRequestDeadlineMs() {
        return requestDeadlineMs;
    }

    public int getMaxRequestBytes() {
        return maxRequestBytes;
    }

    public int getMaxStringLength() {
        return maxStringLength;
    }

    public int getMaxAddressCandidates() {
        return maxAddressCandidates;
    }

    public int getAuthTimestampSkewMs() {
        return authTimestampSkewMs;
    }

    public int getAuthNonceTtlMs() {
        return authNonceTtlMs;
    }

    public boolean isAllowGlobalSecretFallback() {
        return allowGlobalSecretFallback;
    }

    public String resolveSecretForServer(String serverId) {
        String secret = serverSecrets.get(trimToEmpty(serverId));
        if (secret != null) {
            return secret;
        }
        return allowGlobalSecretFallback ? sharedSecret : "";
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
                + "  # 请求会用 listener bridge secret 签名；后端 LmCore 必须配置相同的 server.proxy-bridge bridge secret。" + separator
                + "  enabled: true" + separator
                + "  timeout-ms: 5000" + separator
                + "  # 1.13+ 要求命名空间格式；Bukkit 1.12.2 仍要求最多 20 字符。后端 LmCore 配置必须保持一致。" + separator
                + "  channel: \"lmcore:ps\"" + separator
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

    private static Map<String, String> loadServerSecrets(Configuration root) {
        Map<String, String> secrets = new LinkedHashMap<String, String>();
        if (root == null) {
            return secrets;
        }
        putPlainServerSecrets(root.getSection("server-auth.secrets"), secrets);
        putServerSecretFiles(root.getSection("server-auth.secret-files"), secrets);
        putServerSecretEnv(root.getSection("server-auth.secret-env"), secrets);
        return secrets;
    }

    private static void putPlainServerSecrets(Configuration section, Map<String, String> secrets) {
        if (section == null) {
            return;
        }
        for (String serverId : section.getKeys()) {
            putSecret(secrets, serverId, section.getString(serverId));
        }
    }

    private static void putServerSecretFiles(Configuration section, Map<String, String> secrets) {
        if (section == null) {
            return;
        }
        for (String serverId : section.getKeys()) {
            putSecret(secrets, serverId, readFile(trimToEmpty(section.getString(serverId))));
        }
    }

    private static void putServerSecretEnv(Configuration section, Map<String, String> secrets) {
        if (section == null) {
            return;
        }
        for (String serverId : section.getKeys()) {
            putSecret(secrets, serverId, readEnv(trimToEmpty(section.getString(serverId))));
        }
    }

    private static void putSecret(Map<String, String> secrets, String serverId, String secret) {
        String normalizedServerId = trimToEmpty(serverId);
        String normalizedSecret = trimToEmpty(secret);
        if (!normalizedServerId.isEmpty() && !normalizedSecret.isEmpty()) {
            secrets.put(normalizedServerId, normalizedSecret);
        }
    }

    private static Map<String, String> validateServerSecrets(Map<String, String> input) {
        Map<String, String> secrets = new LinkedHashMap<String, String>();
        if (input == null) {
            return secrets;
        }
        for (Map.Entry<String, String> entry : input.entrySet()) {
            String serverId = trimToEmpty(entry.getKey());
            String secret = trimToEmpty(entry.getValue());
            if (serverId.isEmpty() || secret.isEmpty()) {
                continue;
            }
            if (secret.getBytes(StandardCharsets.UTF_8).length < MIN_SHARED_SECRET_BYTES) {
                throw new IllegalStateException("Bridge secret for server " + serverId
                        + " must be at least " + MIN_SHARED_SECRET_BYTES + " UTF-8 bytes");
            }
            secrets.put(serverId, secret);
        }
        return secrets;
    }

    private static String requireSharedSecret(String value) {
        String normalized = trimToEmpty(value);
        if (normalized.isEmpty()) {
            throw new IllegalStateException("Bridge secret must not be empty");
        }
        if (normalized.getBytes(StandardCharsets.UTF_8).length < MIN_SHARED_SECRET_BYTES) {
            throw new IllegalStateException("Bridge secret must be at least "
                    + MIN_SHARED_SECRET_BYTES + " UTF-8 bytes");
        }
        return normalized;
    }

    private static String resolveSharedSecret(Configuration root) {
        if (root == null) {
            return "";
        }
        String envName = trimToEmpty(root.getString("listener.shared-secret-env", ""));
        String fromEnv = readEnv(envName);
        if (!fromEnv.isEmpty()) {
            return fromEnv;
        }

        String filePath = trimToEmpty(root.getString("listener.shared-secret-file", ""));
        String fromFile = readFile(filePath);
        if (!fromFile.isEmpty()) {
            return fromFile;
        }

        return trimToEmpty(root.getString("listener.shared-secret", ""));
    }

    private static String readEnv(String name) {
        if (name.isEmpty()) {
            return "";
        }
        return trimToEmpty(System.getenv(name));
    }

    private static String readFile(String path) {
        if (path.isEmpty()) {
            return "";
        }
        try {
            return trimToEmpty(new String(Files.readAllBytes(new File(path).toPath()), StandardCharsets.UTF_8));
        } catch (IOException exception) {
            return "";
        }
    }

    private static String trimToEmpty(String value) {
        return value == null ? "" : value.trim();
    }
}
