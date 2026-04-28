package cc.mcstory.lmcore.internal.item;

import cc.mcstory.lmcore.api.ItemLibraryProvider;
import cc.mcstory.lmcore.api.ItemResolveResult;
import org.bukkit.entity.Player;

interface ItemLibraryAdapter {
    ItemLibraryProvider provider();

    ItemResolveResult resolve(Player player, ParsedItemLibraryExpression expression);
}
