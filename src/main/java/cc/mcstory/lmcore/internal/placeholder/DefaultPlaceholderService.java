package cc.mcstory.lmcore.internal.placeholder;

import cc.mcstory.lmcore.api.PlaceholderService;
import me.clip.placeholderapi.PlaceholderAPI;
import org.bukkit.Bukkit;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;

public final class DefaultPlaceholderService implements PlaceholderService {
    private volatile boolean enabled = true;

    public void reload(FileConfiguration config) {
        enabled = config.getBoolean("placeholder.enabled", true);
    }

    @Override
    public boolean isAvailable() {
        return enabled && Bukkit.getPluginManager().isPluginEnabled("PlaceholderAPI");
    }

    @Override
    public String parse(Player player, String text) {
        if (text == null) {
            return "";
        }
        if (!isAvailable()) {
            return text;
        }
        return PlaceholderAPI.setPlaceholders(player, text);
    }

    @Override
    public List<String> parseList(Player player, List<String> lines) {
        List<String> result = new ArrayList<String>();
        if (lines == null) {
            return result;
        }
        for (String line : lines) {
            result.add(parse(player, line));
        }
        return result;
    }

    @Override
    public String statusMessage() {
        if (!enabled) {
            return "disabled by config";
        }
        return isAvailable() ? "available" : "missing";
    }
}
