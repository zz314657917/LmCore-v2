package cc.mcstory.lmcore.api;

import org.bukkit.entity.Player;

import java.util.List;

public interface PlaceholderService {
    boolean isAvailable();

    String parse(Player player, String text);

    List<String> parseList(Player player, List<String> lines);

    String statusMessage();
}
