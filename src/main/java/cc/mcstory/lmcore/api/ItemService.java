package cc.mcstory.lmcore.api;

import org.bukkit.Material;
import org.bukkit.inventory.ItemStack;

import java.util.List;
import java.util.UUID;

public interface ItemService {
    CoreItemBuilder builder(Material material);

    CoreItemBuilder builder(Material material, int amount);

    CoreItemBuilder builder(Material material, int amount, short durability);

    CoreItemBuilder builder(ItemStack itemStack);

    ItemStack emptySlot();

    ItemStack playerHead(String playerName, String displayName, List<String> lore);

    ItemStack playerHead(UUID uuid, String displayName, List<String> lore);
}
