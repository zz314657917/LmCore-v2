package cc.mcstory.lmcore.api;

public enum ItemLibraryProvider {
    MYTHIC_MOBS("mm"),
    NEIGE_ITEMS("ni"),
    UNKNOWN("unknown");

    private final String key;

    ItemLibraryProvider(String key) {
        this.key = key;
    }

    public String key() {
        return key;
    }
}
