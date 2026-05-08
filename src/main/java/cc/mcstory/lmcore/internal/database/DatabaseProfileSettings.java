package cc.mcstory.lmcore.internal.database;

import java.util.Objects;

final class DatabaseProfileSettings {
    boolean enabled;
    String driver;
    String host;
    int port;
    String database;
    String username;
    String password;
    String params;
    int maximumPoolSize;
    int minimumIdle;
    long connectionTimeoutMs;
    long idleTimeoutMs;
    long maxLifetimeMs;
    long leakDetectionThresholdMs;

    DatabaseProfileSettings() {
    }

    DatabaseProfileSettings(DatabaseProfileSettings other) {
        this.enabled = other.enabled;
        this.driver = other.driver;
        this.host = other.host;
        this.port = other.port;
        this.database = other.database;
        this.username = other.username;
        this.password = other.password;
        this.params = other.params;
        this.maximumPoolSize = other.maximumPoolSize;
        this.minimumIdle = other.minimumIdle;
        this.connectionTimeoutMs = other.connectionTimeoutMs;
        this.idleTimeoutMs = other.idleTimeoutMs;
        this.maxLifetimeMs = other.maxLifetimeMs;
        this.leakDetectionThresholdMs = other.leakDetectionThresholdMs;
    }

    static DatabaseProfileSettings defaults() {
        DatabaseProfileSettings settings = new DatabaseProfileSettings();
        settings.enabled = false;
        settings.driver = "auto";
        settings.host = "127.0.0.1";
        settings.port = 3306;
        settings.database = "minecraft";
        settings.username = "root";
        settings.password = "";
        settings.params = "useSSL=false&useUnicode=true&characterEncoding=utf8&serverTimezone=Asia/Shanghai";
        settings.maximumPoolSize = 10;
        settings.minimumIdle = 2;
        settings.connectionTimeoutMs = 10000L;
        settings.idleTimeoutMs = 600000L;
        settings.maxLifetimeMs = 1800000L;
        settings.leakDetectionThresholdMs = 0L;
        return settings;
    }

    @Override
    public boolean equals(Object other) {
        if (this == other) {
            return true;
        }
        if (!(other instanceof DatabaseProfileSettings)) {
            return false;
        }
        DatabaseProfileSettings that = (DatabaseProfileSettings) other;
        return enabled == that.enabled
                && port == that.port
                && maximumPoolSize == that.maximumPoolSize
                && minimumIdle == that.minimumIdle
                && connectionTimeoutMs == that.connectionTimeoutMs
                && idleTimeoutMs == that.idleTimeoutMs
                && maxLifetimeMs == that.maxLifetimeMs
                && leakDetectionThresholdMs == that.leakDetectionThresholdMs
                && Objects.equals(driver, that.driver)
                && Objects.equals(host, that.host)
                && Objects.equals(database, that.database)
                && Objects.equals(username, that.username)
                && Objects.equals(password, that.password)
                && Objects.equals(params, that.params);
    }

    @Override
    public int hashCode() {
        return Objects.hash(enabled, driver, host, port, database, username, password, params,
                maximumPoolSize, minimumIdle, connectionTimeoutMs, idleTimeoutMs, maxLifetimeMs, leakDetectionThresholdMs);
    }
}
