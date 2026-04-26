package cc.mcstory.lmcore.api;

import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.List;

public interface MessageService {
    String prefix();

    String color(String text);

    List<String> colorList(List<String> lines);

    void send(CommandSender sender, String message);

    void sendPrefixed(CommandSender sender, String message);

    void sendClickable(Player player, String text, String hoverText, String command, boolean suggestCommand);

    void sendPage(CommandSender sender, String title, List<String> lines, int page, int pageSize, String commandPrefix);
}
