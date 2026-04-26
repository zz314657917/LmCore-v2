package cc.mcstory.lmcore.internal.config;

import cc.mcstory.lmcore.api.ConfigService;
import cc.mcstory.lmcore.api.MessageBundle;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.Plugin;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;

public final class DefaultConfigService implements ConfigService {
    @Override
    public void saveResourceIfMissing(Plugin plugin, String resourceName) {
        File file = dataFile(plugin, resourceName);
        if (file.exists()) {
            return;
        }
        InputStream resource = plugin.getResource(resourceName);
        if (resource == null) {
            return;
        }
        try {
            plugin.saveResource(resourceName, false);
        } finally {
            try {
                resource.close();
            } catch (IOException ignored) {
            }
        }
    }

    @Override
    public YamlConfiguration loadYaml(Plugin plugin, String fileName) {
        return YamlConfiguration.loadConfiguration(dataFile(plugin, fileName));
    }

    @Override
    public YamlConfiguration reloadYaml(Plugin plugin, String fileName) {
        return loadYaml(plugin, fileName);
    }

    @Override
    public MessageBundle messageBundle(Plugin plugin, String fileName, String prefixPath) {
        saveResourceIfMissing(plugin, fileName);
        return new MessageBundle(loadYaml(plugin, fileName), prefixPath);
    }

    @Override
    public File dataFile(Plugin plugin, String fileName) {
        return new File(plugin.getDataFolder(), fileName);
    }
}
