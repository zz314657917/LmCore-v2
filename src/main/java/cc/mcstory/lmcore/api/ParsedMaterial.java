package cc.mcstory.lmcore.api;

import org.bukkit.Material;
import org.bukkit.inventory.ItemStack;

public final class ParsedMaterial {
    private final Material material;
    private final short durability;
    private final boolean durabilitySpecified;

    public ParsedMaterial(Material material, short durability, boolean durabilitySpecified) {
        this.material = material;
        this.durability = durability;
        this.durabilitySpecified = durabilitySpecified;
    }

    public Material getMaterial() {
        return material;
    }

    public short getDurability() {
        return durability;
    }

    public boolean isDurabilitySpecified() {
        return durabilitySpecified;
    }

    public ItemStack toItemStack(int amount) {
        return durabilitySpecified ? new ItemStack(material, amount, durability) : new ItemStack(material, amount);
    }
}
