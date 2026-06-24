package pers.neige.neigeitems.manager;

public final class ItemManager {
    public static final ItemManager INSTANCE = create();

    private ItemManager() {
    }

    private static ItemManager create() {
        throw new NoClassDefFoundError("simulated neige linkage");
    }
}
