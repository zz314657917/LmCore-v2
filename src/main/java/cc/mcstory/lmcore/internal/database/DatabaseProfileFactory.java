package cc.mcstory.lmcore.internal.database;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;

import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;

class DatabaseProfileFactory {
    DatabaseProfileState build(String profileName, DatabaseProfileSettings settings) throws SQLException {
        if (!settings.enabled) {
            return DatabaseProfileState.disabled(profileName, "disabled by config", settings);
        }

        String selectedDriver = selectDriver(settings.driver);
        if (selectedDriver == null) {
            throw new SQLException("No MySQL driver found. Tried com.mysql.jdbc.Driver and com.mysql.cj.jdbc.Driver.");
        }

        String jdbcUrl = buildJdbcUrl(settings);
        HikariConfig hikari = new HikariConfig();
        hikari.setPoolName("LmCore-Hikari-" + profileName);
        hikari.setDriverClassName(selectedDriver);
        hikari.setJdbcUrl(jdbcUrl);
        hikari.setUsername(settings.username);
        hikari.setPassword(settings.password);
        hikari.setMaximumPoolSize(Math.max(1, settings.maximumPoolSize));
        hikari.setMinimumIdle(Math.max(0, Math.min(settings.minimumIdle, hikari.getMaximumPoolSize())));
        hikari.setConnectionTimeout(Math.max(1000L, settings.connectionTimeoutMs));
        hikari.setIdleTimeout(Math.max(10000L, settings.idleTimeoutMs));
        hikari.setMaxLifetime(Math.max(30000L, settings.maxLifetimeMs));
        if (settings.leakDetectionThresholdMs > 0L) {
            hikari.setLeakDetectionThreshold(settings.leakDetectionThresholdMs);
        }

        HikariDataSource dataSource = createDataSource(hikari);
        try {
            test(dataSource);
        } catch (SQLException exception) {
            dataSource.close();
            throw exception;
        } catch (RuntimeException exception) {
            dataSource.close();
            throw exception;
        }
        return DatabaseProfileState.available(profileName, dataSource, jdbcUrl, selectedDriver, settings);
    }

    HikariDataSource createDataSource(HikariConfig hikari) {
        return new HikariDataSource(hikari);
    }

    void test(HikariDataSource source) throws SQLException {
        Connection connection = null;
        Statement statement = null;
        try {
            connection = source.getConnection();
            statement = connection.createStatement();
            statement.execute("SELECT 1");
        } finally {
            if (statement != null) {
                statement.close();
            }
            if (connection != null) {
                connection.close();
            }
        }
    }

    private String selectDriver(String configured) {
        String value = configured == null ? "auto" : configured.trim();
        if (value.length() == 0 || "auto".equalsIgnoreCase(value)) {
            if (isClassVisible("com.mysql.jdbc.Driver")) {
                return "com.mysql.jdbc.Driver";
            }
            if (isClassVisible("com.mysql.cj.jdbc.Driver")) {
                return "com.mysql.cj.jdbc.Driver";
            }
            return null;
        }
        if ("legacy".equalsIgnoreCase(value)) {
            value = "com.mysql.jdbc.Driver";
        } else if ("cj".equalsIgnoreCase(value) || "mysql8".equalsIgnoreCase(value)) {
            value = "com.mysql.cj.jdbc.Driver";
        }
        return isClassVisible(value) ? value : null;
    }

    private boolean isClassVisible(String className) {
        try {
            Class.forName(className);
            return true;
        } catch (ClassNotFoundException exception) {
            return false;
        }
    }

    private String buildJdbcUrl(DatabaseProfileSettings settings) {
        String base = "jdbc:mysql://" + settings.host + ":" + settings.port + "/" + settings.database;
        if (settings.params == null || settings.params.trim().length() == 0) {
            return base;
        }
        return base + "?" + settings.params.trim();
    }
}
