package cc.mcstory.lmcore.api;

import org.bukkit.Material;
import org.bukkit.entity.Player;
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

    default ItemResolveResult resolveLibraryItem(Player player, String expression) {
        return ItemResolveResult.failure(
                ItemLibraryProvider.UNKNOWN,
                "",
                0,
                "Library item resolving is not supported by this ItemService implementation"
        );
    }

    default ItemGiveResult giveLibraryItem(Player player, String expression) {
        return ItemGiveResult.failure(
                ItemLibraryProvider.UNKNOWN,
                "",
                expression,
                0,
                "Library item giving is not supported by this ItemService implementation"
        );
    }
}
