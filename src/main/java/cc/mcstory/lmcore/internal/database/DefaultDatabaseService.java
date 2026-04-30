package cc.mcstory.lmcore.internal.database;

import cc.mcstory.lmcore.api.DatabaseRegistryService;
import cc.mcstory.lmcore.api.DatabaseService;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.plugin.java.JavaPlugin;

import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.logging.Level;

public final class DefaultDatabaseService implements DatabaseService, DatabaseRegistryService {
    private static final String DEFAULT_PROFILE = "default";

    private final JavaPlugin plugin;

    private volatile Map<String, ProfileState> profiles = initialProfiles();
    private volatile List<String> configuredProfiles = Collections.singletonList(DEFAULT_PROFILE);
    private volatile boolean legacyConfigDetected;
    private volatile String combinedStatusMessage = "disabled by config";

    public DefaultDatabaseService(JavaPlugin plugin) {
        this.plugin = plugin;
    }

    public synchronized DatabaseReloadResult reload(FileConfiguration config) {
        Map<String, ProfileState> current = profiles;
        LinkedHashMap<String, ProfileSettings> desiredProfiles = loadDesiredProfiles(config);
        LinkedHashMap<String, ProfileState> nextProfiles = new LinkedHashMap<String, ProfileState>();
        List<String> messages = new ArrayList<String>();
        boolean success = true;

        for (Map.Entry<String, ProfileSettings> entry : desiredProfiles.entrySet()) {
            String profileName = entry.getKey();
            ProfileSettings settings = entry.getValue();
            ProfileState oldState = current.get(profileName);
            if (oldState != null && oldState.canReuse(settings)) {
                nextProfiles.put(profileName, oldState);
                messages.add(reloadMessage(profileName, oldState.statusMessage + ", unchanged"));
                continue;
            }
            try {
                ProfileState nextState = buildProfileState(profileName, settings);
                nextProfiles.put(profileName, nextState);
                messages.add(reloadMessage(profileName, nextState.statusMessage));
            } catch (Exception exception) {
                success = false;
                plugin.getLogger().log(Level.WARNING, "数据库 profile 重载失败: " + profileName, exception);
                if (oldState != null) {
                    nextProfiles.put(profileName, oldState);
                    messages.add(reloadMessage(profileName, "failed, " + rootMessage(exception) + ", keeping previous " + oldState.statusMessage));
                } else {
                    ProfileState failedState = ProfileState.failed(profileName, "failed, " + rootMessage(exception), settings);
                    nextProfiles.put(profileName, failedState);
                    messages.add(reloadMessage(profileName, failedState.statusMessage));
                }
            }
        }

        profiles = Collections.unmodifiableMap(nextProfiles);
        configuredProfiles = Collections.unmodifiableList(new ArrayList<String>(nextProfiles.keySet()));
        combinedStatusMessage = buildCombinedStatus(nextProfiles);
        closeRemovedProfiles(current, nextProfiles);

        if (legacyConfigDetected) {
            messages.add("database: legacy top-level database.* detected, migrate to database.default.* when convenient");
        }
        return new DatabaseReloadResult(success, messages);
    }

    @Override
    public DatabaseService database() {
        return this;
    }

    @Override
    public DatabaseService database(String profileName) {
        String normalized = normalizeProfileName(profileName);
        if (DEFAULT_PROFILE.equals(normalized)) {
            return this;
        }
        return new ProfileView(this, normalized);
    }

    @Override
    public List<String> configuredProfiles() {
        return configuredProfiles;
    }

    public List<String> pluginProfiles() {
        List<String> values = new ArrayList<String>();
        for (String profileName : configuredProfiles) {
            if (!DEFAULT_PROFILE.equals(profileName)) {
                values.add(profileName);
            }
        }
        return values;
    }

    public boolean hasConfiguredProfile(String profileName) {
        return profiles.containsKey(normalizeProfileName(profileName));
    }

    @Override
    public boolean isLegacyConfigDetected() {
        return legacyConfigDetected;
    }

    @Override
    public boolean isEnabled() {
        return getProfileState(DEFAULT_PROFILE).enabled;
    }

    @Override
    public boolean isAvailable() {
        return isStateAvailable(getProfileState(DEFAULT_PROFILE));
    }

    @Override
    public Connection getConnection() throws SQLException {
        return getConnection(DEFAULT_PROFILE);
    }

    @Override
    public boolean testConnection() {
        return testConnection(DEFAULT_PROFILE);
    }

    @Override
    public String jdbcUrl() {
        return getProfileState(DEFAULT_PROFILE).jdbcUrl;
    }

    @Override
    public String driverClassName() {
        return getProfileState(DEFAULT_PROFILE).driverClassName;
    }

    @Override
    public String statusMessage() {
        return combinedStatusMessage;
    }

    public synchronized void shutdown() {
        Map<String, ProfileState> current = profiles;
        profiles = initialProfiles();
        configuredProfiles = Collections.singletonList(DEFAULT_PROFILE);
        combinedStatusMessage = "shutdown";
        for (ProfileState state : current.values()) {
            close(state);
        }
    }

    private Connection getConnection(String requestedProfile) throws SQLException {
        ResolvedProfile resolved = resolveProfile(requestedProfile);
        if (!isStateAvailable(resolved.state)) {
            throw new SQLException("LmCore database service is not available for profile " + profileLabel(requestedProfile) + ": " + profileStatus(requestedProfile));
        }
        return resolved.state.dataSource.getConnection();
    }

    private boolean testConnection(String requestedProfile) {
        ResolvedProfile resolved = resolveProfile(requestedProfile);
        if (!isStateAvailable(resolved.state)) {
            return false;
        }
        try {
            test(resolved.state.dataSource);
            return true;
        } catch (SQLException exception) {
            plugin.getLogger().warning("数据库连接测试失败(" + profileLabel(requestedProfile) + "): " + exception.getMessage());
            return false;
        }
    }

    private String profileStatus(String requestedProfile) {
        ResolvedProfile resolved = resolveProfile(requestedProfile);
        if (resolved.fallback) {
            return "fallback to default, " + resolved.state.statusMessage;
        }
        return resolved.state.statusMessage;
    }

    private ProfileState getProfileState(String profileName) {
        return resolveProfile(profileName).state;
    }

    private ResolvedProfile resolveProfile(String requestedProfile) {
        String normalized = normalizeProfileName(requestedProfile);
        Map<String, ProfileState> current = profiles;
        ProfileState direct = current.get(normalized);
        if (direct != null) {
            return new ResolvedProfile(normalized, direct, false);
        }
        ProfileState fallback = current.get(DEFAULT_PROFILE);
        if (fallback == null) {
            fallback = ProfileState.disabled(DEFAULT_PROFILE, "disabled by config", null);
        }
        return new ResolvedProfile(DEFAULT_PROFILE, fallback, !DEFAULT_PROFILE.equals(normalized));
    }

    private boolean isStateAvailable(ProfileState state) {
        return state != null && state.dataSource != null && !state.dataSource.isClosed();
    }

    private LinkedHashMap<String, ProfileSettings> loadDesiredProfiles(FileConfiguration config) {
        LinkedHashMap<String, ProfileSettings> desired = new LinkedHashMap<String, ProfileSettings>();
        ConfigurationSection databaseSection = config.getConfigurationSection("database");
        boolean hasDefaultSection = databaseSection != null && databaseSection.isConfigurationSection("default");
        boolean hasPluginsSection = databaseSection != null && databaseSection.isConfigurationSection("plugins");
        boolean hasLegacyFields = hasLegacyFields(databaseSection);

        legacyConfigDetected = !hasDefaultSection && hasLegacyFields;

        ProfileSettings builtinDefaults = ProfileSettings.defaults();
        ProfileSettings defaultSettings;
        if (hasDefaultSection) {
            defaultSettings = loadProfileSettings(databaseSection.getConfigurationSection("default"), builtinDefaults);
        } else if (hasLegacyFields) {
            defaultSettings = loadProfileSettings(databaseSection, builtinDefaults);
        } else {
            defaultSettings = builtinDefaults;
        }
        desired.put(DEFAULT_PROFILE, defaultSettings);

        if (hasPluginsSection) {
            ConfigurationSection pluginsSection = databaseSection.getConfigurationSection("plugins");
            for (String pluginName : pluginsSection.getKeys(false)) {
                if (!pluginsSection.isConfigurationSection(pluginName)) {
                    continue;
                }
                desired.put(pluginName, loadProfileSettings(pluginsSection.getConfigurationSection(pluginName), defaultSettings));
            }
        }

        return desired;
    }

    private boolean hasLegacyFields(ConfigurationSection section) {
        if (section == null) {
            return false;
        }
        return section.contains("enabled")
                || section.contains("driver")
                || section.contains("host")
                || section.contains("port")
                || section.contains("database")
                || section.contains("username")
                || section.contains("password")
                || section.contains("params")
                || section.isConfigurationSection("pool");
    }

    private ProfileSettings loadProfileSettings(ConfigurationSection section, ProfileSettings base) {
        ProfileSettings settings = new ProfileSettings(base);
        if (section == null) {
            return settings;
        }

        if (section.contains("enabled")) {
            settings.enabled = section.getBoolean("enabled");
        }
        if (section.contains("driver")) {
            settings.driver = section.getString("driver", settings.driver);
        }
        if (section.contains("host")) {
            settings.host = section.getString("host", settings.host);
        }
        if (section.contains("port")) {
            settings.port = section.getInt("port", settings.port);
        }
        if (section.contains("database")) {
            settings.database = section.getString("database", settings.database);
        }
        if (section.contains("username")) {
            settings.username = section.getString("username", settings.username);
        }
        if (section.contains("password")) {
            settings.password = section.getString("password", settings.password);
        }
        if (section.contains("params")) {
            settings.params = section.getString("params", settings.params);
        }
        if (section.contains("pool.maximum-pool-size")) {
            settings.maximumPoolSize = section.getInt("pool.maximum-pool-size", settings.maximumPoolSize);
        }
        if (section.contains("pool.minimum-idle")) {
            settings.minimumIdle = section.getInt("pool.minimum-idle", settings.minimumIdle);
        }
        if (section.contains("pool.connection-timeout-ms")) {
            settings.connectionTimeoutMs = section.getLong("pool.connection-timeout-ms", settings.connectionTimeoutMs);
        }
        if (section.contains("pool.idle-timeout-ms")) {
            settings.idleTimeoutMs = section.getLong("pool.idle-timeout-ms", settings.idleTimeoutMs);
        }
        if (section.contains("pool.max-lifetime-ms")) {
            settings.maxLifetimeMs = section.getLong("pool.max-lifetime-ms", settings.maxLifetimeMs);
        }
        if (section.contains("pool.leak-detection-threshold-ms")) {
            settings.leakDetectionThresholdMs = section.getLong("pool.leak-detection-threshold-ms", settings.leakDetectionThresholdMs);
        }
        return settings;
    }

    private ProfileState buildProfileState(String profileName, ProfileSettings settings) throws SQLException {
        if (!settings.enabled) {
            return ProfileState.disabled(profileName, "disabled by config", settings);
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

        HikariDataSource dataSource = new HikariDataSource(hikari);
        try {
            test(dataSource);
        } catch (SQLException exception) {
            dataSource.close();
            throw exception;
        } catch (RuntimeException exception) {
            dataSource.close();
            throw exception;
        }
        return ProfileState.available(profileName, dataSource, jdbcUrl, selectedDriver, settings);
    }

    private void closeRemovedProfiles(Map<String, ProfileState> oldProfiles, Map<String, ProfileState> newProfiles) {
        Set<ProfileState> retained = Collections.newSetFromMap(new IdentityHashMap<ProfileState, Boolean>());
        retained.addAll(newProfiles.values());
        for (ProfileState oldState : oldProfiles.values()) {
            if (!retained.contains(oldState)) {
                close(oldState);
            }
        }
    }

    private void close(ProfileState state) {
        if (state != null && state.dataSource != null && !state.dataSource.isClosed()) {
            state.dataSource.close();
        }
    }

    private void test(HikariDataSource source) throws SQLException {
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

    private String buildJdbcUrl(ProfileSettings settings) {
        String base = "jdbc:mysql://" + settings.host + ":" + settings.port + "/" + settings.database;
        if (settings.params == null || settings.params.trim().length() == 0) {
            return base;
        }
        return base + "?" + settings.params.trim();
    }

    private String buildCombinedStatus(Map<String, ProfileState> states) {
        ProfileState defaultState = states.get(DEFAULT_PROFILE);
        if (defaultState == null) {
            return "disabled by config";
        }
        int pluginProfileCount = Math.max(0, states.size() - 1);
        if (pluginProfileCount == 0) {
            return defaultState.statusMessage;
        }
        return "default=" + defaultState.statusMessage + ", plugin-profiles=" + pluginProfileCount;
    }

    private String reloadMessage(String profileName, String message) {
        if (DEFAULT_PROFILE.equals(profileName)) {
            return "database(default): " + message;
        }
        return "database(" + profileName + "): " + message;
    }

    private String rootMessage(Throwable throwable) {
        Throwable current = throwable;
        while (current.getCause() != null) {
            current = current.getCause();
        }
        return current.getMessage() == null ? current.getClass().getSimpleName() : current.getMessage();
    }

    private String normalizeProfileName(String profileName) {
        if (profileName == null) {
            return DEFAULT_PROFILE;
        }
        String value = profileName.trim();
        return value.length() == 0 ? DEFAULT_PROFILE : value;
    }

    private String profileLabel(String profileName) {
        String normalized = normalizeProfileName(profileName);
        return DEFAULT_PROFILE.equals(normalized) ? DEFAULT_PROFILE : normalized;
    }

    private Map<String, ProfileState> initialProfiles() {
        LinkedHashMap<String, ProfileState> values = new LinkedHashMap<String, ProfileState>();
        values.put(DEFAULT_PROFILE, ProfileState.disabled(DEFAULT_PROFILE, "disabled by config", null));
        return Collections.unmodifiableMap(values);
    }

    private static final class ProfileSettings {
        private boolean enabled;
        private String driver;
        private String host;
        private int port;
        private String database;
        private String username;
        private String password;
        private String params;
        private int maximumPoolSize;
        private int minimumIdle;
        private long connectionTimeoutMs;
        private long idleTimeoutMs;
        private long maxLifetimeMs;
        private long leakDetectionThresholdMs;

        private ProfileSettings() {
        }

        private ProfileSettings(ProfileSettings other) {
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

        private static ProfileSettings defaults() {
            ProfileSettings settings = new ProfileSettings();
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
            if (!(other instanceof ProfileSettings)) {
                return false;
            }
            ProfileSettings that = (ProfileSettings) other;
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

    private static final class ProfileState {
        private final String profileName;
        private final boolean enabled;
        private final HikariDataSource dataSource;
        private final String jdbcUrl;
        private final String driverClassName;
        private final String statusMessage;
        private final ProfileSettings settings;

        private ProfileState(String profileName, boolean enabled, HikariDataSource dataSource, String jdbcUrl, String driverClassName, String statusMessage, ProfileSettings settings) {
            this.profileName = profileName;
            this.enabled = enabled;
            this.dataSource = dataSource;
            this.jdbcUrl = jdbcUrl;
            this.driverClassName = driverClassName;
            this.statusMessage = statusMessage;
            this.settings = settings == null ? null : new ProfileSettings(settings);
        }

        private static ProfileState available(String profileName, HikariDataSource dataSource, String jdbcUrl, String driverClassName, ProfileSettings settings) {
            return new ProfileState(profileName, true, dataSource, jdbcUrl, driverClassName, "available, driver=" + driverClassName, settings);
        }

        private static ProfileState disabled(String profileName, String statusMessage, ProfileSettings settings) {
            return new ProfileState(profileName, false, null, "", "", statusMessage, settings);
        }

        private static ProfileState failed(String profileName, String statusMessage, ProfileSettings settings) {
            return new ProfileState(profileName, true, null, "", "", statusMessage, settings);
        }

        private boolean canReuse(ProfileSettings desiredSettings) {
            if (settings == null || desiredSettings == null || !settings.equals(desiredSettings)) {
                return false;
            }
            if (!desiredSettings.enabled) {
                return !enabled || dataSource == null || dataSource.isClosed();
            }
            return enabled && dataSource != null && !dataSource.isClosed();
        }
    }

    private static final class ResolvedProfile {
        private final String actualProfileName;
        private final ProfileState state;
        private final boolean fallback;

        private ResolvedProfile(String actualProfileName, ProfileState state, boolean fallback) {
            this.actualProfileName = actualProfileName;
            this.state = state;
            this.fallback = fallback;
        }
    }

    private static final class ProfileView implements DatabaseService {
        private final DefaultDatabaseService owner;
        private final String requestedProfile;

        private ProfileView(DefaultDatabaseService owner, String requestedProfile) {
            this.owner = owner;
            this.requestedProfile = requestedProfile;
        }

        @Override
        public boolean isEnabled() {
            return owner.resolveProfile(requestedProfile).state.enabled;
        }

        @Override
        public boolean isAvailable() {
            return owner.isStateAvailable(owner.resolveProfile(requestedProfile).state);
        }

        @Override
        public Connection getConnection() throws SQLException {
            return owner.getConnection(requestedProfile);
        }

        @Override
        public boolean testConnection() {
            return owner.testConnection(requestedProfile);
        }

        @Override
        public String jdbcUrl() {
            return owner.resolveProfile(requestedProfile).state.jdbcUrl;
        }

        @Override
        public String driverClassName() {
            return owner.resolveProfile(requestedProfile).state.driverClassName;
        }

        @Override
        public String statusMessage() {
            return owner.profileStatus(requestedProfile);
        }
    }
}
