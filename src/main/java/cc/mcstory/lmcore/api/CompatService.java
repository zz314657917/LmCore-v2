package cc.mcstory.lmcore.api;

import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.List;
import java.util.UUID;

public interface CompatService {
    String bukkitVersion();

    int majorVersion();

    int minorVersion();

    boolean isLegacy();

    boolean isModern();

    boolean isAtLeast(int major, int minor);

    Material matchMaterial(String name, Material fallback);

    ParsedMaterial parseMaterial(String input, Material fallback);

    Material playerHeadMaterial();

    short playerHeadData();

    Material glassPaneMaterial();

    Material writableBookMaterial();

    Material spawnEggMaterial();

    ItemStack createPlayerHead(String playerName, String displayName, List<String> lore);

    ItemStack createPlayerHead(UUID uuid, String displayName, List<String> lore);

    void sendActionBar(Player player, String message);

    void sendTitle(Player player, String title, String subtitle, int fadeIn, int stay, int fadeOut);

    String statusMessage();
}
