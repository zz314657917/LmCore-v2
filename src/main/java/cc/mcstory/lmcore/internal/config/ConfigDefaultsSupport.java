package cc.mcstory.lmcore.internal.config;

import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;

public final class ConfigDefaultsSupport {
    private ConfigDefaultsSupport() {
    }

    public static void syncPluginConfig(JavaPlugin plugin) {
        if (plugin == null) {
            return;
        }
        plugin.reloadConfig();
        YamlConfiguration defaults = loadDefaults(plugin);
        if (defaults == null) {
            return;
        }
        applyDefaults((YamlConfiguration) plugin.getConfig(), defaults);
        plugin.saveConfig();
        plugin.reloadConfig();
    }

    public static void applyDefaults(YamlConfiguration config, YamlConfiguration defaults) {
        if (config == null || defaults == null) {
            return;
        }
        config.setDefaults(defaults);
        config.options().copyDefaults(true);
    }

    private static YamlConfiguration loadDefaults(JavaPlugin plugin) {
        InputStream input = plugin.getResource("config.yml");
        if (input == null) {
            return null;
        }
        InputStreamReader reader = new InputStreamReader(input, StandardCharsets.UTF_8);
        try {
            return YamlConfiguration.loadConfiguration(reader);
        } finally {
            try {
                reader.close();
            } catch (IOException ignored) {
            }
            try {
                input.close();
            } catch (IOException ignored) {
            }
        }
    }
}
