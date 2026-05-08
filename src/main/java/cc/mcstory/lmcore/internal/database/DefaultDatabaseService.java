package cc.mcstory.lmcore.internal.database;

import cc.mcstory.lmcore.api.DatabaseRegistryService;
import cc.mcstory.lmcore.api.DatabaseService;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.plugin.java.JavaPlugin;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.logging.Level;

public final class DefaultDatabaseService implements DatabaseService, DatabaseRegistryService {
    private static final String DEFAULT_PROFILE = "default";

    private final JavaPlugin plugin;
    private final DatabaseProfileLoader profileLoader;
    private final DatabaseProfileFactory profileFactory;

    private volatile Map<String, DatabaseProfileState> profiles = initialProfiles();
    private volatile List<String> configuredProfiles = Collections.singletonList(DEFAULT_PROFILE);
    private volatile boolean legacyConfigDetected;
    private volatile String combinedStatusMessage = "disabled by config";

    public DefaultDatabaseService(JavaPlugin plugin) {
        this(plugin, new DatabaseProfileLoader(DEFAULT_PROFILE), new DatabaseProfileFactory());
    }

    DefaultDatabaseService(JavaPlugin plugin, DatabaseProfileLoader profileLoader, DatabaseProfileFactory profileFactory) {
        this.plugin = plugin;
        this.profileLoader = profileLoader;
        this.profileFactory = profileFactory;
    }

    public synchronized DatabaseReloadResult reload(FileConfiguration config) {
        Map<String, DatabaseProfileState> current = profiles;
        DatabaseProfileLoader.LoadedProfiles loadedProfiles = profileLoader.load(config);
        LinkedHashMap<String, DatabaseProfileSettings> desiredProfiles = loadedProfiles.profiles();
        LinkedHashMap<String, DatabaseProfileState> nextProfiles = new LinkedHashMap<String, DatabaseProfileState>();
        List<String> messages = new ArrayList<String>();
        boolean success = true;

        legacyConfigDetected = loadedProfiles.legacyConfigDetected();

        for (Map.Entry<String, DatabaseProfileSettings> entry : desiredProfiles.entrySet()) {
            String profileName = entry.getKey();
            DatabaseProfileSettings settings = entry.getValue();
            DatabaseProfileState oldState = current.get(profileName);
            if (oldState != null && oldState.canReuse(settings)) {
                nextProfiles.put(profileName, oldState);
                messages.add(reloadMessage(profileName, oldState.statusMessage + ", unchanged"));
                continue;
            }
            try {
                DatabaseProfileState nextState = profileFactory.build(profileName, settings);
                nextProfiles.put(profileName, nextState);
                messages.add(reloadMessage(profileName, nextState.statusMessage));
            } catch (Exception exception) {
                success = false;
                logReloadFailure(profileName, exception);
                if (oldState != null) {
                    nextProfiles.put(profileName, oldState);
                    messages.add(reloadMessage(profileName, "failed, " + rootMessage(exception) + ", keeping previous " + oldState.statusMessage));
                } else {
                    DatabaseProfileState failedState = DatabaseProfileState.failed(profileName, "failed, " + rootMessage(exception), settings);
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
        Map<String, DatabaseProfileState> current = profiles;
        profiles = initialProfiles();
        configuredProfiles = Collections.singletonList(DEFAULT_PROFILE);
        combinedStatusMessage = "shutdown";
        for (DatabaseProfileState state : current.values()) {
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
            profileFactory.test(resolved.state.dataSource);
            return true;
        } catch (SQLException exception) {
            logConnectionTestFailure(requestedProfile, exception);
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

    private DatabaseProfileState getProfileState(String profileName) {
        return resolveProfile(profileName).state;
    }

    private ResolvedProfile resolveProfile(String requestedProfile) {
        String normalized = normalizeProfileName(requestedProfile);
        Map<String, DatabaseProfileState> current = profiles;
        DatabaseProfileState direct = current.get(normalized);
        if (direct != null) {
            return new ResolvedProfile(normalized, direct, false);
        }
        DatabaseProfileState fallback = current.get(DEFAULT_PROFILE);
        if (fallback == null) {
            fallback = DatabaseProfileState.disabled(DEFAULT_PROFILE, "disabled by config", null);
        }
        return new ResolvedProfile(DEFAULT_PROFILE, fallback, !DEFAULT_PROFILE.equals(normalized));
    }

    private boolean isStateAvailable(DatabaseProfileState state) {
        return state != null && state.dataSource != null && !state.dataSource.isClosed();
    }

    private void closeRemovedProfiles(Map<String, DatabaseProfileState> oldProfiles, Map<String, DatabaseProfileState> newProfiles) {
        Set<DatabaseProfileState> retained = Collections.newSetFromMap(new IdentityHashMap<DatabaseProfileState, Boolean>());
        retained.addAll(newProfiles.values());
        for (DatabaseProfileState oldState : oldProfiles.values()) {
            if (!retained.contains(oldState)) {
                close(oldState);
            }
        }
    }

    private void close(DatabaseProfileState state) {
        if (state != null && state.dataSource != null && !state.dataSource.isClosed()) {
            state.dataSource.close();
        }
    }

    private String buildCombinedStatus(Map<String, DatabaseProfileState> states) {
        DatabaseProfileState defaultState = states.get(DEFAULT_PROFILE);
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

    private void logReloadFailure(String profileName, Exception exception) {
        if (plugin != null) {
            plugin.getLogger().log(Level.WARNING, "数据库 profile 重载失败: " + profileName, exception);
        }
    }

    private void logConnectionTestFailure(String requestedProfile, SQLException exception) {
        if (plugin != null) {
            plugin.getLogger().warning("数据库连接测试失败(" + profileLabel(requestedProfile) + "): " + exception.getMessage());
        }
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

    private Map<String, DatabaseProfileState> initialProfiles() {
        LinkedHashMap<String, DatabaseProfileState> values = new LinkedHashMap<String, DatabaseProfileState>();
        values.put(DEFAULT_PROFILE, DatabaseProfileState.disabled(DEFAULT_PROFILE, "disabled by config", null));
        return Collections.unmodifiableMap(values);
    }

    private static final class ResolvedProfile {
        private final String actualProfileName;
        private final DatabaseProfileState state;
        private final boolean fallback;

        private ResolvedProfile(String actualProfileName, DatabaseProfileState state, boolean fallback) {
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
