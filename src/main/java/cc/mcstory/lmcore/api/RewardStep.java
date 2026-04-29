package cc.mcstory.lmcore.api;

public final class RewardStep {
    public enum Type {
        ECONOMY_DEPOSIT,
        ITEM_GIVE
    }

    private final Type type;
    private final CurrencyRef currency;
    private final String amountExpression;
    private final String itemExpression;

    private RewardStep(Type type, CurrencyRef currency, String amountExpression, String itemExpression) {
        this.type = type;
        this.currency = currency == null ? CurrencyRef.vault() : currency;
        this.amountExpression = amountExpression == null ? "" : amountExpression;
        this.itemExpression = itemExpression == null ? "" : itemExpression;
    }

    public static RewardStep deposit(CurrencyRef currency, String amountExpression) {
        return new RewardStep(Type.ECONOMY_DEPOSIT, currency, amountExpression, "");
    }

    public static RewardStep giveItem(String itemExpression) {
        return new RewardStep(Type.ITEM_GIVE, null, "", itemExpression);
    }

    public Type getType() {
        return type;
    }

    public CurrencyRef getCurrency() {
        return currency;
    }

    public String getAmountExpression() {
        return amountExpression;
    }

    public String getItemExpression() {
        return itemExpression;
    }

    public String originalInput() {
        if (type == Type.ITEM_GIVE) {
            return type.name() + ":" + itemExpression;
        }
        return type.name() + ":" + currency.key() + ":" + amountExpression;
    }
}
