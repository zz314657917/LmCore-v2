package cc.mcstory.lmcore.api;

public final class ActionStep {
    public enum Type {
        ECONOMY_WITHDRAW,
        ECONOMY_DEPOSIT,
        ITEM_GIVE
    }

    private final Type type;
    private final CurrencyRef currency;
    private final String amountExpression;
    private final String itemExpression;

    private ActionStep(Type type, CurrencyRef currency, String amountExpression, String itemExpression) {
        this.type = type;
        this.currency = currency;
        this.amountExpression = amountExpression == null ? "" : amountExpression;
        this.itemExpression = itemExpression == null ? "" : itemExpression;
    }

    public static ActionStep withdraw(CurrencyRef currency, String amountExpression) {
        return new ActionStep(Type.ECONOMY_WITHDRAW, currency == null ? CurrencyRef.vault() : currency, amountExpression, "");
    }

    public static ActionStep deposit(CurrencyRef currency, String amountExpression) {
        return new ActionStep(Type.ECONOMY_DEPOSIT, currency == null ? CurrencyRef.vault() : currency, amountExpression, "");
    }

    public static ActionStep giveItem(String itemExpression) {
        return new ActionStep(Type.ITEM_GIVE, null, "", itemExpression);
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
        return type.name() + ":" + (currency == null ? "" : currency.key()) + ":" + amountExpression;
    }
}
