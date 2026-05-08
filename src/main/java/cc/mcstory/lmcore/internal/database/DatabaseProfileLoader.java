package cc.mcstory.lmcore.internal.database;

import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;

import java.util.LinkedHashMap;

final class DatabaseProfileLoader {
    private final String defaultProfile;

    DatabaseProfileLoader(String defaultProfile) {
        this.defaultProfile = defaultProfile;
    }

    LoadedProfiles load(FileConfiguration config) {
        LinkedHashMap<String, DatabaseProfileSettings> desired = new LinkedHashMap<String, DatabaseProfileSettings>();
        ConfigurationSection databaseSection = config.getConfigurationSection("database");
        boolean hasDefaultSection = databaseSection != null && databaseSection.isConfigurationSection("default");
        boolean hasPluginsSection = databaseSection != null && databaseSection.isConfigurationSection("plugins");
        boolean hasLegacyFields = hasLegacyFields(databaseSection);
        boolean legacyConfigDetected = !hasDefaultSection && hasLegacyFields;

        DatabaseProfileSettings builtinDefaults = DatabaseProfileSettings.defaults();
        DatabaseProfileSettings defaultSettings;
        if (hasDefaultSection) {
            defaultSettings = loadProfileSettings(databaseSection.getConfigurationSection("default"), builtinDefaults);
        } else if (hasLegacyFields) {
            defaultSettings = loadProfileSettings(databaseSection, builtinDefaults);
        } else {
            defaultSettings = builtinDefaults;
        }
        desired.put(defaultProfile, defaultSettings);

        if (hasPluginsSection) {
            ConfigurationSection pluginsSection = databaseSection.getConfigurationSection("plugins");
            for (String pluginName : pluginsSection.getKeys(false)) {
                if (!pluginsSection.isConfigurationSection(pluginName)) {
                    continue;
                }
                desired.put(pluginName, loadProfileSettings(pluginsSection.getConfigurationSection(pluginName), defaultSettings));
            }
        }

        return new LoadedProfiles(desired, legacyConfigDetected);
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

    private DatabaseProfileSettings loadProfileSettings(ConfigurationSection section, DatabaseProfileSettings base) {
        DatabaseProfileSettings settings = new DatabaseProfileSettings(base);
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

    static final class LoadedProfiles {
        private final LinkedHashMap<String, DatabaseProfileSettings> profiles;
        private final boolean legacyConfigDetected;

        private LoadedProfiles(LinkedHashMap<String, DatabaseProfileSettings> profiles, boolean legacyConfigDetected) {
            this.profiles = profiles;
            this.legacyConfigDetected = legacyConfigDetected;
        }

        LinkedHashMap<String, DatabaseProfileSettings> profiles() {
            return profiles;
        }

        boolean legacyConfigDetected() {
            return legacyConfigDetected;
        }
    }
}
