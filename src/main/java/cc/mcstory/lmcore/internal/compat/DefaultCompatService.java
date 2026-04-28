package cc.mcstory.lmcore.internal.compat;

import cc.mcstory.lmcore.api.CompatService;
import cc.mcstory.lmcore.api.MessageService;
import cc.mcstory.lmcore.api.ParsedMaterial;
import net.md_5.bungee.api.ChatMessageType;
import net.md_5.bungee.api.chat.TextComponent;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.OfflinePlayer;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.SkullMeta;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

public final class DefaultCompatService implements CompatService {
    private final MessageService messages;
    private final String bukkitVersion;
    private final int majorVersion;
    private final int minorVersion;
    private volatile boolean actionBarFallbackToChat = true;

    public DefaultCompatService(MessageService messages) {
        this.messages = messages;
        this.bukkitVersion = Bukkit.getBukkitVersion();
        int[] parsed = parseVersion(bukkitVersion);
        this.majorVersion = parsed[0];
        this.minorVersion = parsed[1];
    }

    public void reload(FileConfiguration config) {
        actionBarFallbackToChat = config.getBoolean("compat.actionbar-fallback-to-chat", true);
    }

    @Override
    public String bukkitVersion() {
        return bukkitVersion;
    }

    @Override
    public int majorVersion() {
        return majorVersion;
    }

    @Override
    public int minorVersion() {
        return minorVersion;
    }

    @Override
    public boolean isLegacy() {
        return majorVersion < 1 || (majorVersion == 1 && minorVersion <= 12);
    }

    @Override
    public boolean isModern() {
        return !isLegacy();
    }

    @Override
    public boolean isAtLeast(int major, int minor) {
        return majorVersion > major || (majorVersion == major && minorVersion >= minor);
    }

    @Override
    public Material matchMaterial(String name, Material fallback) {
        if (name == null || name.trim().isEmpty()) {
            return fallback;
        }
        Material material = safeMatchMaterial(name.trim());
        if (material != null) {
            return material;
        }
        try {
            return Material.valueOf(name.trim().toUpperCase());
        } catch (IllegalArgumentException ignored) {
            return fallback;
        }
    }

    @Override
    public ParsedMaterial parseMaterial(String input, Material fallback) {
        if (input == null || input.trim().isEmpty()) {
            return new ParsedMaterial(fallback, (short) 0, false);
        }
        String[] parts = input.trim().split(":", 2);
        Material material = matchMaterial(parts[0], fallback);
        if (parts.length == 2) {
            try {
                return new ParsedMaterial(material, Short.parseShort(parts[1]), true);
            } catch (NumberFormatException ignored) {
                return new ParsedMaterial(material, (short) 0, false);
            }
        }
        return new ParsedMaterial(material, (short) 0, false);
    }

    @Override
    public Material playerHeadMaterial() {
        return matchMaterialByNames("PLAYER_HEAD", "SKULL_ITEM", Material.STONE);
    }

    @Override
    public short playerHeadData() {
        return isModern() ? (short) 0 : (short) 3;
    }

    @Override
    public Material glassPaneMaterial() {
        return matchMaterialByNames("GRAY_STAINED_GLASS_PANE", "THIN_GLASS", Material.STONE);
    }

    @Override
    public Material writableBookMaterial() {
        return matchMaterialByNames("WRITABLE_BOOK", "BOOK_AND_QUILL", Material.BOOK);
    }

    @Override
    public Material spawnEggMaterial() {
        return matchMaterialByNames("SPAWN_EGG", "MONSTER_EGG", Material.EGG);
    }

    @Override
    public ItemStack createPlayerHead(String playerName, String displayName, List<String> lore) {
        OfflinePlayer owner = Bukkit.getOfflinePlayer(playerName == null ? "" : playerName);
        return createPlayerHead(owner, playerName, displayName, lore);
    }

    @Override
    public ItemStack createPlayerHead(UUID uuid, String displayName, List<String> lore) {
        OfflinePlayer owner = Bukkit.getOfflinePlayer(uuid);
        String legacyName = owner == null || owner.getName() == null ? "" : owner.getName();
        return createPlayerHead(owner, legacyName, displayName, lore);
    }

    @Override
    public void sendActionBar(Player player, String message) {
        if (player == null) {
            return;
        }
        try {
            player.spigot().sendMessage(ChatMessageType.ACTION_BAR, TextComponent.fromLegacyText(messages.color(message)));
        } catch (Throwable t) {
            if (actionBarFallbackToChat) {
                player.sendMessage(messages.color(message));
            }
        }
    }

    @Override
    public void sendTitle(Player player, String title, String subtitle, int fadeIn, int stay, int fadeOut) {
        if (player == null) {
            return;
        }
        try {
            player.sendTitle(messages.color(title), messages.color(subtitle), fadeIn, stay, fadeOut);
        } catch (Throwable t) {
            player.sendMessage(messages.color(title + " " + subtitle));
        }
    }

    @Override
    public String statusMessage() {
        return "bukkit=" + bukkitVersion + ", legacy=" + isLegacy() + ", modern=" + isModern();
    }

    private ItemStack createPlayerHead(OfflinePlayer owner, String legacyName, String displayName, List<String> lore) {
        ItemStack head = new ItemStack(playerHeadMaterial(), 1, playerHeadData());
        ItemMeta rawMeta = head.getItemMeta();
        if (!(rawMeta instanceof SkullMeta)) {
            return head;
        }
        SkullMeta meta = (SkullMeta) rawMeta;
        meta.setDisplayName(messages.color(displayName));
        meta.setLore(colorList(lore));
        if (isModern()) {
            setOwningPlayer(meta, owner);
        } else {
            setLegacyOwner(meta, legacyName);
        }
        head.setItemMeta(meta);
        return head;
    }

    private void setOwningPlayer(SkullMeta meta, OfflinePlayer owner) {
        try {
            Method method = meta.getClass().getMethod("setOwningPlayer", OfflinePlayer.class);
            method.invoke(meta, owner);
        } catch (Exception ignored) {
            if (owner != null && owner.getName() != null) {
                setLegacyOwner(meta, owner.getName());
            }
        }
    }

    private void setLegacyOwner(SkullMeta meta, String ownerName) {
        if (ownerName == null || ownerName.length() == 0) {
            return;
        }
        try {
            Method method = meta.getClass().getMethod("setOwner", String.class);
            method.invoke(meta, ownerName);
        } catch (Exception ignored) {
        }
    }

    private List<String> colorList(List<String> lines) {
        List<String> result = new ArrayList<String>();
        if (lines == null) {
            return result;
        }
        for (String line : lines) {
            result.add(messages.color(line));
        }
        return result;
    }

    private Material matchMaterialByNames(String modernName, String legacyName, Material fallback) {
        Material material = safeMatchMaterial(isModern() ? modernName : legacyName);
        if (material != null) {
            return material;
        }
        material = safeMatchMaterial(isModern() ? legacyName : modernName);
        return material == null ? fallback : material;
    }

    private Material safeMatchMaterial(String name) {
        if (name == null || name.trim().isEmpty()) {
            return null;
        }
        try {
            return Material.matchMaterial(name.trim());
        } catch (Throwable ignored) {
            return null;
        }
    }

    private int[] parseVersion(String version) {
        if (version == null) {
            return new int[]{1, 12};
        }
        String[] parts = version.split("-")[0].split("\\.");
        try {
            int major = parts.length > 0 ? Integer.parseInt(parts[0]) : 1;
            int minor = parts.length > 1 ? Integer.parseInt(parts[1]) : 12;
            return new int[]{major, minor};
        } catch (NumberFormatException e) {
            return new int[]{1, 12};
        }
    }
}
