package cc.mcstory.lmcore.internal.item;

import cc.mcstory.lmcore.api.ItemLibraryProvider;

final class ParsedItemLibraryExpression {
    private final String source;
    private final ItemLibraryProvider provider;
    private final String id;
    private final String rawParams;
    private final int amount;

    ParsedItemLibraryExpression(String source, ItemLibraryProvider provider, String id, String rawParams, int amount) {
        this.source = source == null ? "" : source;
        this.provider = provider == null ? ItemLibraryProvider.UNKNOWN : provider;
        this.id = id == null ? "" : id;
        this.rawParams = rawParams == null ? "" : rawParams;
        this.amount = amount;
    }

    String getSource() {
        return source;
    }

    ItemLibraryProvider getProvider() {
        return provider;
    }

    String getId() {
        return id;
    }

    String getRawParams() {
        return rawParams;
    }

    int getAmount() {
        return amount;
    }
}
