package cc.mcstory.lmcore.api;

import org.bukkit.ChatColor;
import org.bukkit.configuration.file.YamlConfiguration;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

public final class MessageBundle {
    private final YamlConfiguration config;
    private final String prefixPath;

    public MessageBundle(YamlConfiguration config, String prefixPath) {
        this.config = config;
        this.prefixPath = prefixPath == null || prefixPath.trim().isEmpty() ? "prefix" : prefixPath;
    }

    public String prefix() {
        return color(config.getString(prefixPath, ""));
    }

    public String get(String path) {
        return color(config.getString(path, ""));
    }

    public String get(String path, Map<String, String> replacements) {
        return replace(get(path), replacements);
    }

    public List<String> getList(String path) {
        List<String> result = new ArrayList<String>();
        for (String line : config.getStringList(path)) {
            result.add(color(line));
        }
        return result;
    }

    public String color(String text) {
        return ChatColor.translateAlternateColorCodes('&', text == null ? "" : text);
    }

    public String replace(String text, Map<String, String> replacements) {
        String result = text == null ? "" : text;
        if (replacements == null) {
            return result;
        }
        for (Map.Entry<String, String> entry : replacements.entrySet()) {
            result = result.replace("{" + entry.getKey() + "}", entry.getValue() == null ? "" : entry.getValue());
        }
        return result;
    }
}
