package cc.mcstory.lmcore.internal.database;

import com.zaxxer.hikari.HikariDataSource;

final class DatabaseProfileState {
    final String profileName;
    final boolean enabled;
    final HikariDataSource dataSource;
    final String jdbcUrl;
    final String driverClassName;
    final String statusMessage;
    private final DatabaseProfileSettings settings;

    private DatabaseProfileState(String profileName, boolean enabled, HikariDataSource dataSource, String jdbcUrl, String driverClassName, String statusMessage, DatabaseProfileSettings settings) {
        this.profileName = profileName;
        this.enabled = enabled;
        this.dataSource = dataSource;
        this.jdbcUrl = jdbcUrl;
        this.driverClassName = driverClassName;
        this.statusMessage = statusMessage;
        this.settings = settings == null ? null : new DatabaseProfileSettings(settings);
    }

    static DatabaseProfileState available(String profileName, HikariDataSource dataSource, String jdbcUrl, String driverClassName, DatabaseProfileSettings settings) {
        return new DatabaseProfileState(profileName, true, dataSource, jdbcUrl, driverClassName, "available, driver=" + driverClassName, settings);
    }

    static DatabaseProfileState disabled(String profileName, String statusMessage, DatabaseProfileSettings settings) {
        return new DatabaseProfileState(profileName, false, null, "", "", statusMessage, settings);
    }

    static DatabaseProfileState failed(String profileName, String statusMessage, DatabaseProfileSettings settings) {
        return new DatabaseProfileState(profileName, true, null, "", "", statusMessage, settings);
    }

    boolean canReuse(DatabaseProfileSettings desiredSettings) {
        if (settings == null || desiredSettings == null || !settings.equals(desiredSettings)) {
            return false;
        }
        if (!desiredSettings.enabled) {
            return !enabled || dataSource == null || dataSource.isClosed();
        }
        return enabled && dataSource != null && !dataSource.isClosed();
    }
}
