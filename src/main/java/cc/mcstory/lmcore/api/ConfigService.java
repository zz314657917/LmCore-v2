package cc.mcstory.lmcore.api;

import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.Plugin;

import java.io.File;

public interface ConfigService {
    void saveResourceIfMissing(Plugin plugin, String resourceName);

    YamlConfiguration loadYaml(Plugin plugin, String fileName);

    YamlConfiguration reloadYaml(Plugin plugin, String fileName);

    MessageBundle messageBundle(Plugin plugin, String fileName, String prefixPath);

    File dataFile(Plugin plugin, String fileName);
}
