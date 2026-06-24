package cc.mcstory.lmcore.api;

import org.bukkit.ChatColor;
import org.bukkit.Material;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

public final class CoreItemBuilder {
    private final ItemStack itemStack;
    private ItemMeta itemMeta;

    public CoreItemBuilder(Material material) {
        this(new ItemStack(material));
    }

    public CoreItemBuilder(Material material, int amount) {
        this(new ItemStack(material, amount));
    }

    public CoreItemBuilder(Material material, int amount, short durability) {
        this(new ItemStack(material, amount, durability));
    }

    public CoreItemBuilder(ItemStack itemStack) {
        this.itemStack = itemStack == null ? new ItemStack(Material.STONE) : itemStack.clone();
        this.itemMeta = readItemMeta(this.itemStack);
    }

    public CoreItemBuilder name(String name) {
        if (itemMeta != null) {
            itemMeta.setDisplayName(color(name));
        }
        return this;
    }

    public CoreItemBuilder lore(String... lore) {
        return lore(lore == null ? null : Arrays.asList(lore));
    }

    public CoreItemBuilder lore(List<String> lore) {
        if (itemMeta != null) {
            List<String> colored = new ArrayList<String>();
            if (lore != null) {
                for (String line : lore) {
                    colored.add(color(line));
                }
            }
            itemMeta.setLore(colored);
        }
        return this;
    }

    public CoreItemBuilder addLoreLine(String line) {
        if (itemMeta != null) {
            List<String> lore = itemMeta.getLore();
            if (lore == null) {
                lore = new ArrayList<String>();
            } else {
                lore = new ArrayList<String>(lore);
            }
            lore.add(color(line));
            itemMeta.setLore(lore);
        }
        return this;
    }

    public CoreItemBuilder amount(int amount) {
        itemStack.setAmount(Math.max(1, amount));
        return this;
    }

    public CoreItemBuilder durability(short durability) {
        itemStack.setDurability(durability);
        return this;
    }

    public CoreItemBuilder enchant(Enchantment enchantment, int level) {
        if (itemMeta != null && enchantment != null) {
            itemMeta.addEnchant(enchantment, level, true);
        }
        return this;
    }

    public CoreItemBuilder flags(ItemFlag... flags) {
        if (itemMeta != null && flags != null) {
            itemMeta.addItemFlags(flags);
        }
        return this;
    }

    public CoreItemBuilder hideAttributes() {
        return flags(ItemFlag.HIDE_ATTRIBUTES);
    }

    public CoreItemBuilder glow() {
        if (itemMeta != null) {
            itemMeta.addEnchant(Enchantment.PROTECTION_ENVIRONMENTAL, 1, true);
            itemMeta.addItemFlags(ItemFlag.HIDE_ENCHANTS);
        }
        return this;
    }

    public ItemStack build() {
        if (itemMeta != null) {
            itemStack.setItemMeta(itemMeta);
        }
        return itemStack.clone();
    }

    private String color(String text) {
        return ChatColor.translateAlternateColorCodes('&', text == null ? "" : text);
    }

    private ItemMeta readItemMeta(ItemStack itemStack) {
        try {
            return itemStack.getItemMeta();
        } catch (RuntimeException exception) {
            return null;
        } catch (LinkageError error) {
            return null;
        }
    }
}
