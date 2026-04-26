package cc.mcstory.lmcore.internal.redis;

import org.bukkit.configuration.file.FileConfiguration;

final class RedisRuntimeConfig {
    private final boolean enabled;
    private final String host;
    private final int port;
    private final int database;
    private final String username;
    private final String password;
    private final boolean ssl;
    private final String channel;
    private final int connectTimeoutMillis;
    private final long reconnectDelayMillis;

    RedisRuntimeConfig(boolean enabled, String host, int port, int database,
                       String username, String password, boolean ssl,
                       String channel, int connectTimeoutMillis, long reconnectDelayMillis) {
        this.enabled = enabled;
        this.host = host;
        this.port = port;
        this.database = database;
        this.username = username;
        this.password = password;
        this.ssl = ssl;
        this.channel = channel;
        this.connectTimeoutMillis = connectTimeoutMillis;
        this.reconnectDelayMillis = reconnectDelayMillis;
    }

    static RedisRuntimeConfig from(FileConfiguration config) {
        return new RedisRuntimeConfig(
                config.getBoolean("redis.enabled", false),
                defaultIfBlank(config.getString("redis.host"), "127.0.0.1"),
                positive(config.getInt("redis.port", 6379), 6379),
                Math.max(0, config.getInt("redis.database", 0)),
                emptyToNull(config.getString("redis.username")),
                emptyToNull(config.getString("redis.password")),
                config.getBoolean("redis.ssl", false),
                defaultIfBlank(config.getString("redis.channel"), "lmcore:events"),
                positive(config.getInt("redis.connect-timeout-ms", 3000), 3000),
                Math.max(1000L, config.getLong("redis.reconnect-delay-millis", 5000L))
        );
    }

    boolean enabled() {
        return enabled;
    }

    String host() {
        return host;
    }

    int port() {
        return port;
    }

    int database() {
        return database;
    }

    String username() {
        return username;
    }

    String password() {
        return password;
    }

    boolean ssl() {
        return ssl;
    }

    String channel() {
        return channel;
    }

    int connectTimeoutMillis() {
        return connectTimeoutMillis;
    }

    long reconnectDelayMillis() {
        return reconnectDelayMillis;
    }

    private static int positive(int value, int fallback) {
        return value > 0 ? value : fallback;
    }

    private static String defaultIfBlank(String value, String fallback) {
        if (value == null) {
            return fallback;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? fallback : trimmed;
    }

    private static String emptyToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
