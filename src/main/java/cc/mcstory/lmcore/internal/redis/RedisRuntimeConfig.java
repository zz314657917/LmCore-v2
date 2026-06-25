package cc.mcstory.lmcore.internal.redis;

import org.bukkit.configuration.file.FileConfiguration;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

final class RedisRuntimeConfig {
    static final int MIN_SIGNING_SECRET_BYTES = 32;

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
    private final String signingSecret;

    RedisRuntimeConfig(boolean enabled, String host, int port, int database,
                       String username, String password, boolean ssl,
                       String channel, int connectTimeoutMillis, long reconnectDelayMillis,
                       String signingSecret) {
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
        this.signingSecret = signingSecret;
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
                Math.max(1000L, config.getLong("redis.reconnect-delay-millis", 5000L)),
                resolveSigningSecret(config)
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

    String signingSecret() {
        return signingSecret;
    }

    boolean signingEnabled() {
        return signingSecret != null && signingSecret.length() > 0;
    }

    boolean signingSecretValid() {
        return !signingEnabled() || signingSecret.getBytes(StandardCharsets.UTF_8).length >= MIN_SIGNING_SECRET_BYTES;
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

    private static String resolveSigningSecret(FileConfiguration config) {
        String envName = defaultIfBlank(config.getString("redis.signing-secret-env"), "");
        String fromEnv = readEnv(envName);
        if (!fromEnv.isEmpty()) {
            return fromEnv;
        }

        String filePath = defaultIfBlank(config.getString("redis.signing-secret-file"), "");
        String fromFile = readFile(filePath);
        if (!fromFile.isEmpty()) {
            return fromFile;
        }

        return defaultIfBlank(config.getString("redis.signing-secret"), "");
    }

    private static String readEnv(String name) {
        if (name.isEmpty()) {
            return "";
        }
        return defaultIfBlank(System.getenv(name), "");
    }

    private static String readFile(String path) {
        if (path.isEmpty()) {
            return "";
        }
        try {
            byte[] bytes = Files.readAllBytes(new File(path).toPath());
            return defaultIfBlank(new String(bytes, StandardCharsets.UTF_8), "");
        } catch (IOException exception) {
            return "";
        }
    }
}
