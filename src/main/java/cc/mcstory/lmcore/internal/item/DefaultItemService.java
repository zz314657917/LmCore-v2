package cc.mcstory.lmcore.internal.item;

import cc.mcstory.lmcore.api.CompatService;
import cc.mcstory.lmcore.api.CoreItemBuilder;
import cc.mcstory.lmcore.api.ItemService;
import org.bukkit.Material;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.inventory.ItemStack;

import java.util.List;
import java.util.UUID;

public final class DefaultItemService implements ItemService {
    private final CompatService compat;
    private volatile Material emptySlotMaterial;

    public DefaultItemService(CompatService compat) {
        this.compat = compat;
        this.emptySlotMaterial = compat.glassPaneMaterial();
    }

    public void reload(FileConfiguration config) {
        emptySlotMaterial = compat.matchMaterial(config.getString("items.default-empty-slot-material", ""), compat.glassPaneMaterial());
    }

    @Override
    public CoreItemBuilder builder(Material material) {
        return new CoreItemBuilder(material);
    }

    @Override
    public CoreItemBuilder builder(Material material, int amount) {
        return new CoreItemBuilder(material, amount);
    }

    @Override
    public CoreItemBuilder builder(Material material, int amount, short durability) {
        return new CoreItemBuilder(material, amount, durability);
    }

    @Override
    public CoreItemBuilder builder(ItemStack itemStack) {
        return new CoreItemBuilder(itemStack);
    }

    @Override
    public ItemStack emptySlot() {
        return new CoreItemBuilder(emptySlotMaterial).name(" ").build();
    }

    @Override
    public ItemStack playerHead(String playerName, String displayName, List<String> lore) {
        return compat.createPlayerHead(playerName, displayName, lore);
    }

    @Override
    public ItemStack playerHead(UUID uuid, String displayName, List<String> lore) {
        return compat.createPlayerHead(uuid, displayName, lore);
    }
}
