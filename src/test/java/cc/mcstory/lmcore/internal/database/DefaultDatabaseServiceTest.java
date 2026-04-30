package cc.mcstory.lmcore.internal.database;

import com.zaxxer.hikari.HikariDataSource;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.Test;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.Assert.assertTrue;

public final class DefaultDatabaseServiceTest {
    @Test
    public void unchangedAvailableProfileReusesExistingPoolWithoutDriverProbe() throws Exception {
        DefaultDatabaseService service = new DefaultDatabaseService(null);
        YamlConfiguration config = enabledDatabaseConfig();
        Object settings = loadDefaultSettings(service, config);
        HikariDataSource dataSource = new HikariDataSource();
        installSingleProfile(service, createProfileState(settings, dataSource));

        DatabaseReloadResult result = service.reload(config);

        assertTrue(result.isSuccess());
        assertTrue(result.getMessages().toString().contains("unchanged"));
        assertTrue(currentDefaultDataSource(service) == dataSource);
        assertTrue(!dataSource.isClosed());
        service.shutdown();
        assertTrue(dataSource.isClosed());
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

    private Object loadDefaultSettings(DefaultDatabaseService service, FileConfiguration config) throws Exception {
        Method method = DefaultDatabaseService.class.getDeclaredMethod("loadDesiredProfiles", FileConfiguration.class);
        method.setAccessible(true);
        @SuppressWarnings("unchecked")
        Map<String, Object> profiles = (Map<String, Object>) method.invoke(service, config);
        return profiles.get("default");
    }

    private Object createProfileState(Object settings, HikariDataSource dataSource) throws Exception {
        Class<?> stateType = Class.forName("cc.mcstory.lmcore.internal.database.DefaultDatabaseService$ProfileState");
        for (Constructor<?> constructor : stateType.getDeclaredConstructors()) {
            constructor.setAccessible(true);
            if (constructor.getParameterTypes().length == 7) {
                return constructor.newInstance(
                        "default",
                        true,
                        dataSource,
                        "jdbc:mysql://127.0.0.1:3306/minecraft?useSSL=false&useUnicode=true&characterEncoding=utf8&serverTimezone=Asia/Shanghai",
                        "com.mysql.jdbc.Driver",
                        "available, driver=com.mysql.jdbc.Driver",
                        settings);
            }
            if (constructor.getParameterTypes().length == 6) {
                return constructor.newInstance(
                        "default",
                        true,
                        dataSource,
                        "jdbc:mysql://127.0.0.1:3306/minecraft?useSSL=false&useUnicode=true&characterEncoding=utf8&serverTimezone=Asia/Shanghai",
                        "com.mysql.jdbc.Driver",
                        "available, driver=com.mysql.jdbc.Driver");
            }
        }
        throw new IllegalStateException("ProfileState constructor not found");
    }

    private void installSingleProfile(DefaultDatabaseService service, Object profileState) throws Exception {
        LinkedHashMap<String, Object> values = new LinkedHashMap<String, Object>();
        values.put("default", profileState);
        Field profiles = DefaultDatabaseService.class.getDeclaredField("profiles");
        profiles.setAccessible(true);
        profiles.set(service, Collections.unmodifiableMap(values));
    }

    private HikariDataSource currentDefaultDataSource(DefaultDatabaseService service) throws Exception {
        Field profiles = DefaultDatabaseService.class.getDeclaredField("profiles");
        profiles.setAccessible(true);
        @SuppressWarnings("unchecked")
        Map<String, Object> values = (Map<String, Object>) profiles.get(service);
        Object state = values.get("default");
        Field dataSource = state.getClass().getDeclaredField("dataSource");
        dataSource.setAccessible(true);
        return (HikariDataSource) dataSource.get(state);
    }
}
