package cc.mcstory.lmcore.internal.message;

import cc.mcstory.lmcore.api.MessageService;
import net.md_5.bungee.api.chat.ClickEvent;
import net.md_5.bungee.api.chat.ComponentBuilder;
import net.md_5.bungee.api.chat.HoverEvent;
import net.md_5.bungee.api.chat.TextComponent;
import org.bukkit.ChatColor;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;

public final class DefaultMessageService implements MessageService {
    private volatile String prefix = "&8[&bLmCore&8] &r";

    public void reload(FileConfiguration config) {
        prefix = config.getString("messages.prefix", "&8[&bLmCore&8] &r");
    }

    @Override
    public String prefix() {
        return color(prefix);
    }

    @Override
    public String color(String text) {
        return ChatColor.translateAlternateColorCodes('&', text == null ? "" : text);
    }

    @Override
    public List<String> colorList(List<String> lines) {
        List<String> colored = new ArrayList<String>();
        if (lines == null) {
            return colored;
        }
        for (String line : lines) {
            colored.add(color(line));
        }
        return colored;
    }

    @Override
    public void send(CommandSender sender, String message) {
        if (sender != null) {
            sender.sendMessage(color(message));
        }
    }

    @Override
    public void sendPrefixed(CommandSender sender, String message) {
        send(sender, prefix() + message);
    }

    @Override
    public void sendClickable(Player player, String text, String hoverText, String command, boolean suggestCommand) {
        if (player == null) {
            return;
        }
        TextComponent component = new TextComponent(TextComponent.fromLegacyText(color(text)));
        if (hoverText != null && hoverText.length() > 0) {
            component.setHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT,
                    new ComponentBuilder(color(hoverText)).create()));
        }
        if (command != null && command.length() > 0) {
            component.setClickEvent(new ClickEvent(
                    suggestCommand ? ClickEvent.Action.SUGGEST_COMMAND : ClickEvent.Action.RUN_COMMAND,
                    command
            ));
        }
        player.spigot().sendMessage(component);
    }

    @Override
    public void sendPage(CommandSender sender, String title, List<String> lines, int page, int pageSize, String commandPrefix) {
        if (sender == null) {
            return;
        }
        List<String> safeLines = lines == null ? new ArrayList<String>() : lines;
        int safePageSize = Math.max(1, pageSize);
        int totalPages = Math.max(1, (int) Math.ceil(safeLines.size() / (double) safePageSize));
        int currentPage = Math.max(1, Math.min(page, totalPages));
        int from = Math.min((currentPage - 1) * safePageSize, safeLines.size());
        int to = Math.min(from + safePageSize, safeLines.size());

        send(sender, "&8&m----------&r &b" + title + " &7(" + currentPage + "/" + totalPages + ") &8&m----------");
        for (int i = from; i < to; i++) {
            send(sender, safeLines.get(i));
        }
        sendNavigation(sender, currentPage, totalPages, commandPrefix);
    }

    private void sendNavigation(CommandSender sender, int currentPage, int totalPages, String commandPrefix) {
        if (!(sender instanceof Player) || commandPrefix == null || commandPrefix.length() == 0) {
            return;
        }
        Player player = (Player) sender;
        TextComponent nav = new TextComponent("");
        if (currentPage > 1) {
            TextComponent prev = new TextComponent(TextComponent.fromLegacyText(color("&a[上一页] ")));
            prev.setClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, commandPrefix + " " + (currentPage - 1)));
            prev.setHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT,
                    new ComponentBuilder(color("&7点击查看上一页")).create()));
            nav.addExtra(prev);
        }
        if (currentPage < totalPages) {
            TextComponent next = new TextComponent(TextComponent.fromLegacyText(color("&a[下一页]")));
            next.setClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, commandPrefix + " " + (currentPage + 1)));
            next.setHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT,
                    new ComponentBuilder(color("&7点击查看下一页")).create()));
            nav.addExtra(next);
        }
        if (nav.getExtra() != null && !nav.getExtra().isEmpty()) {
            player.spigot().sendMessage(nav);
        }
    }
}
