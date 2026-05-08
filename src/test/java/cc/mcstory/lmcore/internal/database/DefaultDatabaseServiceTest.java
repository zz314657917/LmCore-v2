package cc.mcstory.lmcore.internal.database;

import cc.mcstory.lmcore.api.DatabaseService;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.Test;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

public final class DefaultDatabaseServiceTest {
    @Test
    public void legacyTopLevelConfigKeepsDefaultProfileAndReportsFallback() {
        DefaultDatabaseService service = new DefaultDatabaseService(null);
        YamlConfiguration config = new YamlConfiguration();
        config.set("database.enabled", false);
        config.set("database.host", "legacy-host");
        config.set("database.database", "legacydb");

        DatabaseReloadResult result = service.reload(config);

        assertTrue(result.isSuccess());
        assertTrue(service.isLegacyConfigDetected());
        assertEquals(Collections.singletonList("default"), service.configuredProfiles());
        assertFalse(service.isEnabled());
        assertFalse(service.isAvailable());
        assertTrue(result.getMessages().toString().contains("legacy top-level database.* detected"));

        DatabaseService missingProfile = service.database("MissingPlugin");
        assertFalse(missingProfile.isEnabled());
        assertFalse(missingProfile.isAvailable());
        assertEquals("", missingProfile.jdbcUrl());
        assertEquals("fallback to default, disabled by config", missingProfile.statusMessage());
    }

    @Test
    public void pluginProfilesInheritDefaultSettingsAndKeepConfiguredOrder() {
        DefaultDatabaseService service = new DefaultDatabaseService(null);
        YamlConfiguration config = new YamlConfiguration();
        config.set("database.default.enabled", false);
        config.set("database.default.host", "default-host");
        config.set("database.default.database", "coredb");
        config.set("database.plugins.LmShop.database", "shopdb");
        config.set("database.plugins.LmVIP.username", "vip-user");

        DatabaseReloadResult result = service.reload(config);

        assertTrue(result.isSuccess());
        assertFalse(service.isLegacyConfigDetected());
        assertEquals(Arrays.asList("default", "LmShop", "LmVIP"), service.configuredProfiles());
        assertEquals(Arrays.asList("LmShop", "LmVIP"), service.pluginProfiles());
        assertTrue(service.hasConfiguredProfile(" LmShop "));
        assertTrue(result.getMessages().toString().contains("database(LmShop): disabled by config"));
        assertEquals("disabled by config", service.database("LmShop").statusMessage());
        assertEquals("fallback to default, disabled by config", service.database("Unknown").statusMessage());
    }

    @Test
    public void unchangedAvailableProfileReusesExistingPoolWithoutDriverProbe() throws Exception {
        DefaultDatabaseService service = new DefaultDatabaseService(null);
        YamlConfiguration config = enabledDatabaseConfig();
        DatabaseProfileSettings settings = loadDefaultSettings(config);
        HikariDataSource dataSource = new HikariDataSource();
        installSingleProfile(service, createProfileState(settings, dataSource));

        DatabaseReloadResult result = service.reload(config);

        assertTrue(result.isSuccess());
        assertTrue(result.getMessages().toString().contains("unchanged"));
        assertSame(dataSource, currentDefaultDataSource(service));
        assertTrue(!dataSource.isClosed());
        service.shutdown();
        assertTrue(dataSource.isClosed());
    }

    @Test
    public void failedReloadKeepsPreviousUsablePoolForThatProfile() throws Exception {
        DefaultDatabaseService service = new DefaultDatabaseService(
                null,
                new DatabaseProfileLoader("default"),
                new ThrowingProfileFactory());
        YamlConfiguration config = enabledDatabaseConfig();
        DatabaseProfileSettings settings = loadDefaultSettings(config);
        HikariDataSource dataSource = new HikariDataSource();
        installSingleProfile(service, createProfileState(settings, dataSource));

        YamlConfiguration changedConfig = enabledDatabaseConfig();
        changedConfig.set("database.default.database", "changed");
        DatabaseReloadResult result = service.reload(changedConfig);

        assertFalse(result.isSuccess());
        assertSame(dataSource, currentDefaultDataSource(service));
        assertFalse(dataSource.isClosed());
        assertTrue(result.getMessages().toString().contains("keeping previous available"));
        service.shutdown();
        assertTrue(dataSource.isClosed());
    }

    @Test
    public void profileFactoryClosesNewDataSourceWhenValidationFails() throws Exception {
        DatabaseProfileSettings settings = DatabaseProfileSettings.defaults();
        settings.enabled = true;
        settings.driver = String.class.getName();
        RecordingDataSource dataSource = new RecordingDataSource();
        DatabaseProfileFactory factory = new DatabaseProfileFactory() {
            @Override
            HikariDataSource createDataSource(HikariConfig hikari) {
                return dataSource;
            }
        };

        try {
            factory.build("default", settings);
            fail("expected SQLException");
        } catch (SQLException expected) {
            assertEquals("validation failed", expected.getMessage());
        }

        assertTrue(dataSource.isClosed());
    }

    @Test
    public void registryFacadeKeepsSynchronizedReloadAndVolatilePublishedState() throws Exception {
        assertTrue(Modifier.isSynchronized(DefaultDatabaseService.class.getDeclaredMethod("reload", FileConfiguration.class).getModifiers()));
        assertTrue(Modifier.isVolatile(DefaultDatabaseService.class.getDeclaredField("profiles").getModifiers()));
        assertTrue(Modifier.isVolatile(DefaultDatabaseService.class.getDeclaredField("configuredProfiles").getModifiers()));
        assertTrue(Modifier.isVolatile(DefaultDatabaseService.class.getDeclaredField("legacyConfigDetected").getModifiers()));
        assertTrue(Modifier.isVolatile(DefaultDatabaseService.class.getDeclaredField("combinedStatusMessage").getModifiers()));
    }

    private YamlConfiguration enabledDatabaseConfig() {
        YamlConfiguration config = new YamlConfiguration();
        config.set("database.default.enabled", true);
        config.set("database.default.driver", "auto");
        config.set("database.default.host", "127.0.0.1");
        config.set("database.default.port", 3306);
        config.set("database.default.database", "minecraft");
        config.set("database.default.username", "root");
        config.set("database.default.password", "");
        config.set("database.default.params", "useSSL=false&useUnicode=true&characterEncoding=utf8&serverTimezone=Asia/Shanghai");
        config.set("database.default.pool.maximum-pool-size", 10);
        config.set("database.default.pool.minimum-idle", 2);
        config.set("database.default.pool.connection-timeout-ms", 10000L);
        config.set("database.default.pool.idle-timeout-ms", 600000L);
        config.set("database.default.pool.max-lifetime-ms", 1800000L);
        config.set("database.default.pool.leak-detection-threshold-ms", 0L);
        return config;
    }

    private DatabaseProfileSettings loadDefaultSettings(FileConfiguration config) {
        return new DatabaseProfileLoader("default").load(config).profiles().get("default");
    }

    private DatabaseProfileState createProfileState(DatabaseProfileSettings settings, HikariDataSource dataSource) {
        return DatabaseProfileState.available(
                "default",
                dataSource,
                "jdbc:mysql://127.0.0.1:3306/minecraft?useSSL=false&useUnicode=true&characterEncoding=utf8&serverTimezone=Asia/Shanghai",
                "com.mysql.jdbc.Driver",
                settings);
    }

    private void installSingleProfile(DefaultDatabaseService service, DatabaseProfileState profileState) throws Exception {
        LinkedHashMap<String, DatabaseProfileState> values = new LinkedHashMap<String, DatabaseProfileState>();
        values.put("default", profileState);
        Field profiles = DefaultDatabaseService.class.getDeclaredField("profiles");
        profiles.setAccessible(true);
        profiles.set(service, Collections.unmodifiableMap(values));
    }

    private HikariDataSource currentDefaultDataSource(DefaultDatabaseService service) throws Exception {
        Field profiles = DefaultDatabaseService.class.getDeclaredField("profiles");
        profiles.setAccessible(true);
        @SuppressWarnings("unchecked")
        Map<String, DatabaseProfileState> values = (Map<String, DatabaseProfileState>) profiles.get(service);
        return values.get("default").dataSource;
    }

    private static final class ThrowingProfileFactory extends DatabaseProfileFactory {
        @Override
        DatabaseProfileState build(String profileName, DatabaseProfileSettings settings) throws SQLException {
            throw new SQLException("build failed");
        }
    }

    private static final class RecordingDataSource extends HikariDataSource {
        private boolean closed;

        @Override
        public Connection getConnection() throws SQLException {
            throw new SQLException("validation failed");
        }

        @Override
        public void close() {
            closed = true;
        }

        @Override
        public boolean isClosed() {
            return closed;
        }
    }
}
