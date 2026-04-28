package cc.mcstory.lmcore.api;

public final class ItemGiveResult {
    private final boolean success;
    private final ItemLibraryProvider provider;
    private final String id;
    private final String expression;
    private final int requestedAmount;
    private final int givenAmount;
    private final int droppedAmount;
    private final String message;

    private ItemGiveResult(boolean success,
                           ItemLibraryProvider provider,
                           String id,
                           String expression,
                           int requestedAmount,
                           int givenAmount,
                           int droppedAmount,
                           String message) {
        this.success = success;
        this.provider = provider == null ? ItemLibraryProvider.UNKNOWN : provider;
        this.id = id == null ? "" : id;
        this.expression = expression == null ? "" : expression;
        this.requestedAmount = requestedAmount;
        this.givenAmount = givenAmount;
        this.droppedAmount = droppedAmount;
        this.message = message == null ? "" : message;
    }

    public static ItemGiveResult success(ItemLibraryProvider provider,
                                         String id,
                                         String expression,
                                         int requestedAmount,
                                         int givenAmount,
                                         int droppedAmount,
                                         String message) {
        return new ItemGiveResult(true, provider, id, expression, requestedAmount, givenAmount, droppedAmount, message);
    }

    public static ItemGiveResult failure(ItemLibraryProvider provider,
                                         String id,
                                         String expression,
                                         int requestedAmount,
                                         String message) {
        return new ItemGiveResult(false, provider, id, expression, requestedAmount, 0, 0, message);
    }

    public boolean isSuccess() {
        return success;
    }

    public ItemLibraryProvider getProvider() {
        return provider;
    }

    public String getId() {
        return id;
    }

    public String getExpression() {
        return expression;
    }

    public int getRequestedAmount() {
        return requestedAmount;
    }

    public int getGivenAmount() {
        return givenAmount;
    }

    public int getDroppedAmount() {
        return droppedAmount;
    }

    public String getMessage() {
        return message;
    }
}
