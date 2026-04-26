package cc.mcstory.lmcore.internal.config;

import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.Test;

import java.lang.reflect.Method;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

public final class ConfigDefaultsSupportTest {
    @Test
    public void applyDefaultsShouldAddMissingKeysWithoutOverwritingExistingValues() throws Exception {
        YamlConfiguration config = new YamlConfiguration();
        config.set("ai.user-agent", "custom-agent");

        YamlConfiguration defaults = new YamlConfiguration();
        defaults.set("ai.user-agent", "okhttp/4.12.0");
        defaults.set("log-cleanup.enabled", true);
        defaults.set("log-cleanup.retention-days", 15);

        invokeApplyDefaults(config, defaults);

        assertEquals("custom-agent", config.getString("ai.user-agent"));
        assertTrue(config.getBoolean("log-cleanup.enabled"));
        assertEquals(15, config.getInt("log-cleanup.retention-days"));
    }

    private void invokeApplyDefaults(YamlConfiguration config, YamlConfiguration defaults) throws Exception {
        Class<?> supportClass = loadSupportClass();
        Method method = supportClass.getMethod("applyDefaults", YamlConfiguration.class, YamlConfiguration.class);
        method.invoke(null, config, defaults);
    }

    private Class<?> loadSupportClass() {
        try {
            return Class.forName("cc.mcstory.lmcore.internal.config.ConfigDefaultsSupport");
        } catch (ClassNotFoundException e) {
            fail("缺少配置默认值同步工具: " + e.getMessage());
            throw new IllegalStateException(e);
        }
    }
}
